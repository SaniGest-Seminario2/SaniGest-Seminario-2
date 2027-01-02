import { describe, expect, it } from 'vitest'
import { summaryOf } from '@/mocks/movements'
import { barWidths, fileSize, signedAmount } from './format'
import { movementFormDefaults, movementSchema, SAME_ACCOUNT, supportProblem, toMovementRequest, type MovementFormValues } from '@/schemas/movements'
import { SUPPORT_MAX_BYTES, type MovementRow } from '@/types/movements'

const TODAY = '2026-12-23'
const createRow = (changes: Partial<MovementRow> = {}): MovementRow => ({
  id: '1', number: 'REC-000001', date: '2026-12-01', concept: 'Cobro', conceptCode: null, sourceNumber: null, category: 'CASH_SALE', type: 'INCOME', origin: 'COLLECTION',
  method: 'TRANSFER', amount: '1500.50', voided: false, ...changes,
})

describe('amount', () => {
  it('"+" on income, "−" on expenses and no sign on transfers', () => {
    expect(signedAmount({ type: 'INCOME', amount: '54870.00' })).toBe('+ RD$ 54,870.00')
    expect(signedAmount({ type: 'EXPENSE', amount: '21450.00' })).toBe('− RD$ 21,450.00')
    expect(signedAmount({ type: 'INTERNAL_TRANSFER', amount: '5000.00' })).toBe('RD$ 5,000.00')
  })

  it('the bars are measured against the largest amount, without dividing by zero', () => {
    expect(barWidths(['200.00', '50.00', '0.00'])).toEqual([100, 25, 0])
    expect(barWidths(['0.00'])).toEqual([0])
    expect(barWidths([])).toEqual([])
  })
})

describe('attachment', () => {
  const problemOfFile = (changes: Partial<Pick<File, 'name' | 'type' | 'size'>> = {}) =>
    supportProblem({ name: 'recibo.pdf', type: 'application/pdf', size: SUPPORT_MAX_BYTES, ...changes })

  it('only PDF, PNG or JPEG, from 1 byte to 5 MB', () => {
    expect(problemOfFile()).toBeNull()
    expect(problemOfFile({ type: 'image/png' })).toBeNull()
    expect(problemOfFile({ type: 'text/html' })).toContain('PDF, PNG o JPEG')
    expect(problemOfFile({ size: SUPPORT_MAX_BYTES + 1 })).toContain('5 MB')
    expect(problemOfFile({ size: 0 })).toContain('vacío')
    expect(problemOfFile({ name: 'a'.repeat(151) })).toContain('150')
  })

  it('readable size', () => {
    expect([1, 348_160, 1_258_291].map(fileSize)).toEqual(['1 KB', '340 KB', '1.2 MB'])
  })
})

describe('validation', () => {
  const errorsOf = (changes: Partial<MovementFormValues>) => {
    const base = { ...movementFormDefaults(TODAY), concept: 'Aporte', account: 'GENERAL_CASH', amount: '10.00' }
    const result = movementSchema({ today: TODAY }).safeParse({ ...base, ...changes })
    return Object.fromEntries((result.error?.issues ?? []).map((issue) => [String(issue.path[0]), issue.message]))
  }

  it('concept and account required; amount greater than 0; date not in the future', () => {
    expect(errorsOf({})).toEqual({})
    expect(errorsOf({ concept: '  ' })).toHaveProperty('concept')
    expect(errorsOf({ account: '' })).toHaveProperty('account')
    expect(errorsOf({ amount: '' })).toHaveProperty('amount')
    expect(errorsOf({ amount: '0.00' })).toHaveProperty('amount')
    expect(errorsOf({ amount: '1.005' })).toHaveProperty('amount')
    expect(errorsOf({ date: '2026-12-24' })).toHaveProperty('date')
    expect(errorsOf({ date: '' })).toHaveProperty('date')
  })

  it('reference required with transfer or check; text limits', () => {
    expect(errorsOf({ method: 'TRANSFER' })).toHaveProperty('reference')
    expect(errorsOf({ method: 'CHECK' })).toHaveProperty('reference')
    expect(errorsOf({ method: 'CARD' })).toEqual({})
    expect(errorsOf({ reference: 'x'.repeat(51) })).toHaveProperty('reference')
    expect(errorsOf({ notes: 'x'.repeat(501) })).toHaveProperty('notes')
  })

  it('a tax payment asks for the tax, and only its body carries it', () => {
    const payment = { type: 'EXPENSE', category: 'TAX_PAYMENT' } as const
    expect(Object.keys(errorsOf(payment))).toEqual(['taxType'])
    expect(errorsOf({ ...payment, taxType: 'IR17' })).toEqual({})
    const values = { ...movementFormDefaults(TODAY), concept: 'IR-17', account: 'GENERAL_CASH', amount: '10.00', taxType: 'IR17' } as const
    expect(toMovementRequest({ ...values, ...payment })).toMatchObject({ category: 'TAX_PAYMENT', taxType: 'IR17' })
    expect(toMovementRequest({ ...values, type: 'EXPENSE', category: 'BANK_FEES' })).not.toHaveProperty('taxType')
  })

  it('internal transfer: destination required and different; requires neither reference nor category', () => {
    const transfer = { type: 'INTERNAL_TRANSFER', category: '', method: 'TRANSFER' } as const
    expect(Object.keys(errorsOf(transfer))).toEqual(['destinationAccount'])
    expect(errorsOf({ ...transfer, destinationAccount: 'GENERAL_CASH' })).toEqual({ destinationAccount: SAME_ACCOUNT })
    expect(errorsOf({ ...transfer, destinationAccount: 'PETTY_CASH' })).toEqual({})
  })

  it('the body does not carry what the type hides, even if it was typed before', () => {
    const values = {
      ...movementFormDefaults(TODAY), concept: 'X', account: 'GENERAL_CASH', destinationAccount: 'PETTY_CASH', party: 'Ana', amount: '10.00',
    }
    expect(toMovementRequest({ ...values, type: 'INTERNAL_TRANSFER' })).toEqual({
      type: 'INTERNAL_TRANSFER', date: TODAY, concept: 'X', account: 'GENERAL_CASH', destinationAccount: 'PETTY_CASH',
      reference: null, amount: '10.00', notes: null,
    })
    expect(toMovementRequest(values)).not.toHaveProperty('destinationAccount')
  })
})

describe('mock summary', () => {
  it('excludes transfers from the totals and the charts, and adds without floating point', () => {
    expect(summaryOf([
      createRow({ amount: '0.10' }), createRow({ amount: '0.20' }),
      createRow({ type: 'EXPENSE', category: 'MAINTENANCE', amount: '1.00', date: '2026-12-02' }),
      createRow({ type: 'INTERNAL_TRANSFER', category: null, amount: '999.00', date: '2026-12-03' }),
    ])).toEqual({
      income: '0.30', expense: '1.00', net: '-0.70', openingBalance: null, closingBalance: null,
      byDay: [{ day: '2026-12-01', income: '0.30', expense: '0.00' }, { day: '2026-12-02', income: '0.00', expense: '1.00' }],
      expensesByCategory: [{ category: 'MAINTENANCE', total: '1.00' }], categories: ['CASH_SALE', 'MAINTENANCE'],
    })
  })
})
