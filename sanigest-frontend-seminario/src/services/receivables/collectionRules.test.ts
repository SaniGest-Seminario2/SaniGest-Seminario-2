import { describe, expect, it } from 'vitest'
import { withholdingDefaults } from '@/services/shared-ledger/withholding'
import { WITHHELD_OVER_AMOUNT, WITHHELD_REQUIRED } from '@/schemas/sharedLedger'
import {
  AMOUNT_OVER_BALANCE, AMOUNT_POSITIVE, AMOUNT_REQUIRED, balanceAfter, DATE_BEFORE_ISSUE, DATE_IN_FUTURE, paymentSchema,
  REFERENCE_REQUIRED, toPaymentRequest, type PaymentFormValues,
} from '@/schemas/receivables'

const TODAY = '2026-12-23'

describe('collection schema', () => {
  const context = { balance: '1500.50', issueDate: '2026-12-01', today: TODAY, withholdable: { isr: '1271.61', itbis: '228.89' } }
  const createValidValues = (changes: Partial<PaymentFormValues> = {}): PaymentFormValues => ({
    amount: '1500.50', paymentDate: TODAY, method: 'CASH', account: 'c1', reference: '', notes: '',
    isrWithheld: '0.00', itbisWithheld: '0.00', ...withholdingDefaults(), ...changes,
  })
  const issuesOf = (values: PaymentFormValues) =>
    (paymentSchema(context).safeParse(values).error?.issues ?? []).map((issue) => ({ path: issue.path.join('.'), message: issue.message }))

  it('a collection for the exact balance passes', () => {
    expect(issuesOf(createValidValues())).toEqual([])
  })

  it('amount: required, > 0 and ≤ balance (to the cent)', () => {
    expect(issuesOf(createValidValues({ amount: '' }))).toEqual([{ path: 'amount', message: AMOUNT_REQUIRED }])
    expect(issuesOf(createValidValues({ amount: '0.00' }))).toEqual([{ path: 'amount', message: AMOUNT_POSITIVE }])
    expect(issuesOf(createValidValues({ amount: '0.01' }))).toEqual([])
    expect(issuesOf(createValidValues({ amount: '1500.51' }))).toEqual([{ path: 'amount', message: AMOUNT_OVER_BALANCE }])
  })

  it('reference: required with transfer and check; optional with card; ≤ 50', () => {
    expect(issuesOf(createValidValues({ method: 'TRANSFER' }))).toEqual([{ path: 'reference', message: REFERENCE_REQUIRED }])
    expect(issuesOf(createValidValues({ method: 'CHECK', reference: '   ' }))).toEqual([{ path: 'reference', message: REFERENCE_REQUIRED }])
    expect(issuesOf(createValidValues({ method: 'CHECK', reference: 'CHK-001' }))).toEqual([])
    expect(issuesOf(createValidValues({ method: 'CARD' }))).toEqual([])
    expect(issuesOf(createValidValues({ reference: 'x'.repeat(51) }))[0].path).toBe('reference')
    expect(issuesOf(createValidValues({ notes: 'x'.repeat(501) }))[0].path).toBe('notes')
  })

  it('date: between the issue date and today, both included', () => {
    expect(issuesOf(createValidValues({ paymentDate: '2026-12-01' }))).toEqual([])
    expect(issuesOf(createValidValues({ paymentDate: '2026-11-30' }))).toEqual([{ path: 'paymentDate', message: DATE_BEFORE_ISSUE }])
    expect(issuesOf(createValidValues({ paymentDate: '2026-12-24' }))).toEqual([{ path: 'paymentDate', message: DATE_IN_FUTURE }])
    expect(issuesOf(createValidValues({ paymentDate: '2026-02-30' }))[0].path).toBe('paymentDate')
  })

  it('the account is required', () => {
    expect(issuesOf(createValidValues({ account: '' }))).toEqual([{ path: 'account', message: 'Es obligatorio' }])
  })

  it('what the customer withheld: when ticked, > 0, within the amount and what is left to withhold', () => {
    const issuesOfWithheld = (isrWithheld: string, itbisWithheld: string, amount = '1500.50') => issuesOf(createValidValues({ withholds: true, isrWithheld, itbisWithheld, amount }))
    expect(issuesOfWithheld('100.00', '50.00')).toEqual([])
    expect(issuesOfWithheld('0.00', '0.00')).toEqual([{ path: 'isrWithheld', message: WITHHELD_REQUIRED }])
    expect(issuesOfWithheld('100.00', '50.00', '149.99')).toEqual([{ path: 'isrWithheld', message: WITHHELD_OVER_AMOUNT }])
    expect(issuesOfWithheld('1271.62', '0.00')[0].path).toBe('isrWithheld')
    expect(issuesOfWithheld('0.00', '228.90')[0].path).toBe('itbisWithheld')
    // Without the mark, what was typed neither counts nor is sent.
    const unmarked = createValidValues({ isrWithheld: '9999.00' })
    expect(issuesOf(unmarked)).toEqual([])
    expect(toPaymentRequest(paymentSchema(context).parse(unmarked), 3)).not.toHaveProperty('isrWithheld')
  })

  it('only the certificate: neither method nor account', () => {
    const parsed = paymentSchema(context).parse(createValidValues({ amount: '150.00', account: '', method: 'TRANSFER', withholds: true, isrWithheld: '100.00', itbisWithheld: '50.00' }))
    expect(toPaymentRequest(parsed, 3)).toEqual({
      amount: '150.00', paymentDate: TODAY, reference: null, notes: null, isrWithheld: '100.00', itbisWithheld: '50.00', invoiceVersion: 3,
    })
  })

  it("payload: only the contract's properties; empty reference and notes go as null", () => {
    const parsed = paymentSchema(context).parse(createValidValues({ notes: '  ' }))
    expect(toPaymentRequest(parsed, 3)).toEqual({
      amount: '1500.50', paymentDate: TODAY, method: 'CASH', account: 'c1', reference: null, notes: null, invoiceVersion: 3,
    })
    // The one typed before switching to cash does not travel.
    expect(toPaymentRequest(paymentSchema(context).parse(createValidValues({ reference: 'TRX-1' })), 3).reference).toBeNull()
    const withReference = paymentSchema(context).parse(createValidValues({ method: 'TRANSFER', reference: ' TRX-1 ', notes: 'ok' }))
    expect(toPaymentRequest(withReference, 4)).toEqual({
      amount: '1500.50', paymentDate: TODAY, method: 'TRANSFER', account: 'c1', reference: 'TRX-1', notes: 'ok', invoiceVersion: 4,
    })
  })
})

describe('balance after the collection', () => {
  it('exact in decimals (without floating point)', () => {
    expect(balanceAfter('0.30', '0.10')).toEqual({ value: '0.20', negative: false })
    expect(balanceAfter('1500.50', '1500.49')).toEqual({ value: '0.01', negative: false })
    expect(balanceAfter('1500.50', '1500.50')).toEqual({ value: '0.00', negative: false })
    expect(balanceAfter('9999999999999.99', '0.01')).toEqual({ value: '9999999999999.98', negative: false })
  })

  it('negative if it exceeds the balance; without a valid amount, null', () => {
    expect(balanceAfter('100.00', '100.01')).toEqual({ value: '-0.01', negative: true })
    expect(balanceAfter('100.00', '')).toBeNull()
  })
})
