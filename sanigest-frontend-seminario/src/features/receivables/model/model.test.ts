import { describe, expect, it } from 'vitest'
import { agingOf, daysOverdue, isOverdue } from './aging'
import {
  AMOUNT_OVER_BALANCE, AMOUNT_POSITIVE, AMOUNT_REQUIRED, balanceAfter, DATE_BEFORE_ISSUE, DATE_IN_FUTURE, paymentSchema,
  REFERENCE_REQUIRED, toPaymentRequest, type PaymentFormValues,
} from './schemas'

const TODAY = '2026-12-23'

describe('antigüedad y vencida', () => {
  it.each([
    { label: 'vence hoy', due: '2026-12-23', days: 0, bucket: 'CURRENT', overdue: false },
    { label: 'vence mañana', due: '2026-12-24', days: 0, bucket: 'CURRENT', overdue: false },
    { label: 'venció ayer', due: '2026-12-22', days: 1, bucket: 'D1_30', overdue: true },
    { label: '30 días', due: '2026-11-23', days: 30, bucket: 'D1_30', overdue: true },
    { label: '31 días', due: '2026-11-22', days: 31, bucket: 'D31_60', overdue: true },
    { label: '60 días', due: '2026-10-24', days: 60, bucket: 'D31_60', overdue: true },
    { label: '61 días', due: '2026-10-23', days: 61, bucket: 'D61_90', overdue: true },
    { label: '90 días', due: '2026-09-24', days: 90, bucket: 'D61_90', overdue: true },
    { label: '91 días', due: '2026-09-23', days: 91, bucket: 'D90_PLUS', overdue: true },
  ])('$label → $days días, $bucket', ({ due, days, bucket, overdue }) => {
    expect(daysOverdue(due, '100.00', TODAY)).toBe(days)
    expect(agingOf(due, '100.00', TODAY)).toBe(bucket)
    expect(isOverdue(due, '100.00', TODAY)).toBe(overdue)
  })

  it('cruza años y meses sin depender de la zona del navegador', () => {
    expect(daysOverdue('2026-12-31', '1.00', '2027-01-01')).toBe(1)
    expect(daysOverdue('2026-02-28', '1.00', '2026-03-01')).toBe(1)
  })

  it('sin saldo no hay atraso ni tramo', () => {
    expect(daysOverdue('2026-01-01', '0.00', TODAY)).toBe(0)
    expect(agingOf('2026-01-01', '0.00', TODAY)).toBeNull()
    expect(isOverdue('2026-01-01', '0.00', TODAY)).toBe(false)
  })
})

describe('esquema del cobro', () => {
  const context = { balance: '1500.50', issueDate: '2026-12-01', today: TODAY }
  const valid = (changes: Partial<PaymentFormValues> = {}): PaymentFormValues => ({
    amount: '1500.50', paymentDate: TODAY, method: 'CASH', reference: '', notes: '', ...changes,
  })
  const issues = (values: PaymentFormValues) =>
    (paymentSchema(context).safeParse(values).error?.issues ?? []).map((i) => ({ path: i.path.join('.'), message: i.message }))

  it('un cobro por el saldo exacto pasa', () => {
    expect(issues(valid())).toEqual([])
  })

  it('monto: obligatorio, > 0 y ≤ saldo (al centavo)', () => {
    expect(issues(valid({ amount: '' }))).toEqual([{ path: 'amount', message: AMOUNT_REQUIRED }])
    expect(issues(valid({ amount: '0.00' }))).toEqual([{ path: 'amount', message: AMOUNT_POSITIVE }])
    expect(issues(valid({ amount: '0.01' }))).toEqual([])
    expect(issues(valid({ amount: '1500.51' }))).toEqual([{ path: 'amount', message: AMOUNT_OVER_BALANCE }])
  })

  it('referencia: obligatoria con transferencia y cheque; opcional con efectivo y tarjeta; ≤ 50', () => {
    expect(issues(valid({ method: 'TRANSFER' }))).toEqual([{ path: 'reference', message: REFERENCE_REQUIRED }])
    expect(issues(valid({ method: 'CHECK', reference: '   ' }))).toEqual([{ path: 'reference', message: REFERENCE_REQUIRED }])
    expect(issues(valid({ method: 'CHECK', reference: 'CHK-001' }))).toEqual([])
    expect(issues(valid({ method: 'CARD' }))).toEqual([])
    expect(issues(valid({ reference: 'x'.repeat(51) }))[0].path).toBe('reference')
    expect(issues(valid({ notes: 'x'.repeat(501) }))[0].path).toBe('notes')
  })

  it('fecha: entre la emisión y hoy, ambos incluidos', () => {
    expect(issues(valid({ paymentDate: '2026-12-01' }))).toEqual([])
    expect(issues(valid({ paymentDate: '2026-11-30' }))).toEqual([{ path: 'paymentDate', message: DATE_BEFORE_ISSUE }])
    expect(issues(valid({ paymentDate: '2026-12-24' }))).toEqual([{ path: 'paymentDate', message: DATE_IN_FUTURE }])
    expect(issues(valid({ paymentDate: '2026-02-30' }))[0].path).toBe('paymentDate')
  })

  it('payload: sin referencia ni notas vacías, con invoiceVersion', () => {
    const parsed = paymentSchema(context).parse(valid({ notes: '  ' }))
    expect(toPaymentRequest(parsed, 3)).toEqual({ amount: '1500.50', paymentDate: TODAY, method: 'CASH', invoiceVersion: 3 })
  })
})

describe('saldo después del cobro', () => {
  it('exacto en decimales (sin coma flotante)', () => {
    expect(balanceAfter('0.30', '0.10')).toEqual({ value: '0.20', negative: false })
    expect(balanceAfter('1500.50', '1500.49')).toEqual({ value: '0.01', negative: false })
    expect(balanceAfter('1500.50', '1500.50')).toEqual({ value: '0.00', negative: false })
    expect(balanceAfter('9999999999999.99', '0.01')).toEqual({ value: '9999999999999.98', negative: false })
  })

  it('negativo si supera el saldo; sin monto válido, null', () => {
    expect(balanceAfter('100.00', '100.01')).toEqual({ value: '-0.01', negative: true })
    expect(balanceAfter('100.00', '')).toBeNull()
  })
})
