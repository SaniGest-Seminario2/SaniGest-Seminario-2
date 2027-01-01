import { describe, expect, it } from 'vitest'
import {
  appliedByTender, cashDifference, closingNotesRequired, collectionTotals, differenceTone, EXCESS_OVER_CASH, REFERENCE_REQUIRED, TENDERS_RANGE,
  toTenders, validateCollection, type TenderDraft,
} from './cashMath'

const createTender = (method: TenderDraft['method'], amount: string, reference = ''): TenderDraft => ({ method, account: 'c1', amount, reference })

describe('register collection: received, applied, change and new balance', () => {
  it('exact decimals (0.10 + 0.20 = 0.30, no floating point errors)', () => {
    expect(collectionTotals('0.30', [createTender('CASH', '0.10'), createTender('CARD', '0.20')])).toEqual({
      received: '0.30', cash: '0.10', applied: '0.30', change: '0.00', newBalance: '0.00', excessOverCash: false,
    })
  })

  it('a single exact payment method: applied = balance, no change', () => {
    const result = validateCollection('1475.25', [createTender('CASH', '1475.25')], '')
    expect(result.valid).toBe(true)
    expect(result.totals).toMatchObject({ received: '1475.25', applied: '1475.25', change: '0.00', newBalance: '0.00' })
  })

  it('partial payment: applied = received and a balance remains', () => {
    expect(collectionTotals('3835.50', [createTender('TRANSFER', '1000.01')])).toMatchObject({ applied: '1000.01', change: '0.00', newBalance: '2835.49' })
  })

  it('several payment methods with change: the excess comes out of the cash', () => {
    const result = validateCollection('826.00', [createTender('CARD', '500.00'), createTender('CASH', '400.00')], '')
    expect(result.valid).toBe(true)
    expect(result.totals).toMatchObject({ received: '900.00', cash: '400.00', applied: '826.00', change: '74.00', newBalance: '0.00' })
  })

  it("excess without cash: invalid, with the server's text", () => {
    const result = validateCollection('826.00', [createTender('CARD', '900.00')], '')
    expect(result.valid).toBe(false)
    expect(result.totals.excessOverCash).toBe(true)
    expect(result.errors.tenders).toBe(EXCESS_OVER_CASH)
  })

  it('the excess cannot be greater than the cash received (it can be equal)', () => {
    expect(validateCollection('100.00', [createTender('CARD', '90.00'), createTender('CASH', '20.00')], '').valid).toBe(true)
    expect(validateCollection('100.00', [createTender('CARD', '110.00'), createTender('CASH', '5.00')], '').errors.tenders).toBe(EXCESS_OVER_CASH)
  })

  it('reference required with transfer and check, not with card; amounts > 0; between 1 and 5 payment methods', () => {
    const result = validateCollection('100.00', [createTender('TRANSFER', '10.00'), createTender('CHECK', '10.00', ' '), createTender('CARD', '10.00'), createTender('CASH', '0.00')], '')
    expect(result.errors.lines.map((line) => line.reference)).toEqual([REFERENCE_REQUIRED, REFERENCE_REQUIRED, undefined, undefined])
    expect(result.errors.lines[3].amount).toBe('Debe ser mayor que 0')
    expect(validateCollection('100.00', [], '').errors.tenders).toBe(TENDERS_RANGE)
    expect(validateCollection('100.00', Array.from({ length: 6 }, () => createTender('CASH', '1.00')), '').errors.tenders).toBe(TENDERS_RANGE)
  })

  it('each payment method needs its account', () => {
    const result = validateCollection('100.00', [createTender('CASH', '10.00'), { ...createTender('CARD', '10.00'), account: '' }], '')
    expect(result.errors.lines.map((line) => line.account)).toEqual([undefined, 'Es obligatorio'])
    expect(result.valid).toBe(false)
  })

  it('in the body: trimmed reference, and only if it has a value (never with cash)', () => {
    const body = toTenders([createTender('CASH', '1.00', 'x'), createTender('TRANSFER', '2.00', ' T-1 '), createTender('CARD', '3.00', '  ')])
    expect(body).toEqual([
      { method: 'CASH', account: 'c1', amount: '1.00' },
      { method: 'TRANSFER', account: 'c1', amount: '2.00', reference: 'T-1' },
      { method: 'CARD', account: 'c1', amount: '3.00' },
    ])
    expect(body.map((tenderInput) => Object.keys(tenderInput))).toEqual([
      ['method', 'account', 'amount'], ['method', 'account', 'amount', 'reference'], ['method', 'account', 'amount'],
    ])
  })
})

describe('cash count', () => {
  it('difference = counted − expected, with sign and tone', () => {
    expect(cashDifference('3350.00', '3500.00')).toBe('-150.00')
    expect(cashDifference('3500.00', '3500.00')).toBe('0.00')
    expect(cashDifference('3500.10', '3500.00')).toBe('0.10')
    expect(cashDifference('', '3500.00')).toBeNull()
    expect([differenceTone('-150.00'), differenceTone('0.00'), differenceTone('0.10')]).toEqual(['short', 'even', 'over'])
  })

  it('notes required only if the difference is not zero', () => {
    expect(closingNotesRequired('0.00')).toBe(false)
    expect(closingNotesRequired('-0.01')).toBe(true)
    expect(closingNotesRequired('5.00')).toBe(true)
    expect(closingNotesRequired(null)).toBe(false)
  })
})

/** Examples from docs/cash-api.md and cases of the server's `CashPolicy.split`. */
describe('parity with the server', () => {
  it('example from the docs: 2000 in cash + 1000 by card on 2624 → applied 2624.00, change 376.00', () => {
    const tenders = [createTender('CASH', '2000.00'), createTender('CARD', '1000.00', '4412')]
    const result = validateCollection('2624.00', tenders, '')
    expect(result.valid).toBe(true)
    expect(result.totals).toMatchObject({ received: '3000.00', cash: '2000.00', applied: '2624.00', change: '376.00', newBalance: '0.00' })
    // What each payment method applies: the change comes out of the cash.
    expect(appliedByTender('2624.00', tenders)).toEqual(['1624.00', '1000.00'])
  })

  it('the change is taken from the last cash entry and, if not enough, from the previous ones', () => {
    expect(appliedByTender('2950.00', [createTender('CASH', '2000.00'), createTender('CARD', '500.00'), createTender('CASH', '600.00')])).toEqual(['2000.00', '500.00', '450.00'])
    // Change 500: the last cash (100) is not enough; the rest comes out of the previous one.
    expect(appliedByTender('2000.00', [createTender('CASH', '1500.00'), createTender('CASH', '100.00'), createTender('CARD', '900.00')])).toEqual(['1100.00', '0.00', '900.00'])
  })

  it('without change, each payment method applies its amount; same for a partial payment', () => {
    expect(appliedByTender('5000.00', [createTender('CASH', '100.00'), createTender('TRANSFER', '200.00', 'T')])).toEqual(['100.00', '200.00'])
  })

  it('excess ≤ cash: equal is valid, greater is not (400 from the server)', () => {
    expect(validateCollection('100.00', [createTender('CASH', '50.00'), createTender('CARD', '100.00')], '').valid).toBe(true)
    expect(appliedByTender('100.00', [createTender('CASH', '50.00'), createTender('CARD', '100.00')])).toEqual(['0.00', '100.00'])
    expect(validateCollection('100.00', [createTender('CASH', '49.99'), createTender('CARD', '100.01')], '').errors.tenders).toBe(EXCESS_OVER_CASH)
  })
})
