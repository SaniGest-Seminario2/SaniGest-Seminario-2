import { describe, expect, it } from 'vitest'
import { withholdingDefaults } from '@/features/shared-ledger/model/withholding'
import { WITHHELD_OVER_AMOUNT, WITHHELD_REQUIRED } from '@/features/shared-ledger/model/schemas'
import {
  AMOUNT_OVER_BALANCE, AMOUNT_POSITIVE, AMOUNT_REQUIRED, balanceAfter, DATE_BEFORE_ISSUE, DATE_IN_FUTURE, paymentSchema,
  REFERENCE_REQUIRED, toPaymentRequest, type PaymentFormValues,
} from './schemas'

const TODAY = '2026-12-23'

describe('esquema del cobro', () => {
  const context = { balance: '1500.50', issueDate: '2026-12-01', today: TODAY, withholdable: { isr: '1271.61', itbis: '228.89' } }
  const valid = (changes: Partial<PaymentFormValues> = {}): PaymentFormValues => ({
    amount: '1500.50', paymentDate: TODAY, method: 'CASH', account: 'c1', reference: '', notes: '',
    isrWithheld: '0.00', itbisWithheld: '0.00', ...withholdingDefaults(), ...changes,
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

  it('referencia: obligatoria con transferencia y cheque; opcional con tarjeta; ≤ 50', () => {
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

  it('la cuenta es obligatoria', () => {
    expect(issues(valid({ account: '' }))).toEqual([{ path: 'account', message: 'Es obligatorio' }])
  })

  it('lo que retuvo el cliente: con la marca, > 0, dentro del monto y de lo que falta por retener', () => {
    const withheld = (isrWithheld: string, itbisWithheld: string, amount = '1500.50') => issues(valid({ withholds: true, isrWithheld, itbisWithheld, amount }))
    expect(withheld('100.00', '50.00')).toEqual([])
    expect(withheld('0.00', '0.00')).toEqual([{ path: 'isrWithheld', message: WITHHELD_REQUIRED }])
    expect(withheld('100.00', '50.00', '149.99')).toEqual([{ path: 'isrWithheld', message: WITHHELD_OVER_AMOUNT }])
    expect(withheld('1271.62', '0.00')[0].path).toBe('isrWithheld')
    expect(withheld('0.00', '228.90')[0].path).toBe('itbisWithheld')
    // Without the mark, what was typed neither counts nor is sent.
    const unmarked = valid({ isrWithheld: '9999.00' })
    expect(issues(unmarked)).toEqual([])
    expect(toPaymentRequest(paymentSchema(context).parse(unmarked), 3)).not.toHaveProperty('isrWithheld')
  })

  it('solo la constancia: ni método ni cuenta', () => {
    const parsed = paymentSchema(context).parse(valid({ amount: '150.00', account: '', method: 'TRANSFER', withholds: true, isrWithheld: '100.00', itbisWithheld: '50.00' }))
    expect(toPaymentRequest(parsed, 3)).toEqual({
      amount: '150.00', paymentDate: TODAY, reference: null, notes: null, isrWithheld: '100.00', itbisWithheld: '50.00', invoiceVersion: 3,
    })
  })

  it('payload: solo las propiedades del contrato; referencia y notas vacías van null', () => {
    const parsed = paymentSchema(context).parse(valid({ notes: '  ' }))
    expect(toPaymentRequest(parsed, 3)).toEqual({
      amount: '1500.50', paymentDate: TODAY, method: 'CASH', account: 'c1', reference: null, notes: null, invoiceVersion: 3,
    })
    // The one typed before switching to cash does not travel.
    expect(toPaymentRequest(paymentSchema(context).parse(valid({ reference: 'TRX-1' })), 3).reference).toBeNull()
    const withReference = paymentSchema(context).parse(valid({ method: 'TRANSFER', reference: ' TRX-1 ', notes: 'ok' }))
    expect(toPaymentRequest(withReference, 4)).toEqual({
      amount: '1500.50', paymentDate: TODAY, method: 'TRANSFER', account: 'c1', reference: 'TRX-1', notes: 'ok', invoiceVersion: 4,
    })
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
