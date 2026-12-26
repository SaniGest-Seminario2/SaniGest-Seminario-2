import { describe, expect, it } from 'vitest'
import { calculateLine } from '@/features/purchases/model/totals'
import { NO_ADDED_TAXES } from '@/features/shared-ledger/model/addedTaxes'
import { addMoney, calculateLineAmounts } from '@/shared/lib/decimal'
import { creditedTaxes } from './creditNotes'
import { itbisOfProduct, previewLine, previewTotals, proposeDueDate, toInvoiceFormValues, toInvoiceRequest } from './mappers'
import {
  DUE_BEFORE_ISSUE, DUE_DATE_REQUIRED, DUE_NOT_ALLOWED, emptyInvoiceLine, EXEMPT, invoiceFormDefaults, invoiceSchema, LINES_MIN,
  TAX_ID_REQUIRED, TAXES_WITHOUT_NET, type InvoiceFormValues,
} from './schemas'
import type { InvoiceDetail } from './types'
import { taxBreakdown } from './taxBreakdown'

const valid = (changes: Partial<InvoiceFormValues> = {}): InvoiceFormValues => ({
  ...invoiceFormDefaults({ issueDate: '2026-12-15', itbisRate: '18.00' }),
  customerId: 'c1', customerTaxId: '101000013',
  lines: [{ productId: 'p1', quantity: '2', unitPrice: '100.00', discountPercent: '10', itbis: '18.00' }],
  ...changes,
})
const issuesOf = (values: InvoiceFormValues) =>
  (invoiceSchema(2).safeParse(values).error?.issues ?? []).map((i) => ({ path: i.path.join('.'), message: i.message }))

describe('cálculo: misma regla que compras', () => {
  const cases = [
    { quantity: '2.5', price: '0.33', discountPercent: '10', itbisRate: '18.00' },
    { quantity: '3', price: '1.15', discountPercent: '0', itbisRate: '16.00' },
    { quantity: '1.0005', price: '99999.99', discountPercent: '12.5', itbisRate: '18.00' },
  ]

  it.each(cases)('$quantity × $price con $discountPercent% e ITBIS $itbisRate da lo mismo que una compra', (c) => {
    const invoice = calculateLineAmounts({ quantity: c.quantity, unitPrice: c.price, discountPercent: c.discountPercent, itbisRate: c.itbisRate })
    expect(invoice).toEqual(calculateLine({ quantity: c.quantity, unitCost: c.price, discountPercent: c.discountPercent, itbisRate: c.itbisRate }))
  })

  it('precio: HALF_UP por línea, y los totales suman lo ya redondeado', () => {
    // 2.5 × 0.33 = 0.825 → 0.83; descuento 10% = 0.083 → 0.08; ITBIS 18% de 0.75 = 0.135 → 0.14.
    expect(previewLine({ productId: 'p', quantity: '2.5', unitPrice: '0.33', discountPercent: '10', itbis: '18.00' }))
      .toEqual({ subtotal: '0.83', discount: '0.08', itbis: '0.14', total: '0.89' })
    const line = { productId: 'p', quantity: '1', unitPrice: '0.05', discountPercent: '0', itbis: '18.00' }
    expect(previewTotals([line, line])).toEqual({ subtotal: '0.10', discount: '0.00', itbis: '0.02', total: '0.12' })
  })

  it('descuento del 100%: sin base, sin ITBIS, total 0', () => {
    expect(previewLine({ productId: 'p', quantity: '3', unitPrice: '1250.00', discountPercent: '100', itbis: '18.00' }))
      .toEqual({ subtotal: '3750.00', discount: '3750.00', itbis: '0.00', total: '0.00' })
  })

  // Regla de InvoiceCalculator (billing-service). Su primer vector (3 × 33.335) usa un precio de 3 decimales que el API
  // rechaza (`unitPrice` ≤ 2): aquí el equivalente con datos válidos.
  it('paridad con InvoiceCalculator: HALF_UP (no HALF_EVEN) por línea', () => {
    // 0.5 × 0.01 = 0.005 → 0.01; 10% de 0.01 = 0.001 → 0.00; 18% de 0.01 = 0.0018 → 0.00.
    expect(calculateLineAmounts({ quantity: '0.5', unitPrice: '0.01', discountPercent: '10', itbisRate: '18' }))
      .toEqual({ subtotal: '0.01', discount: '0.00', itbis: '0.00', total: '0.01' })
    // 3 × 33.34 = 100.02; 10% = 10.002 → 10.00; 18% de 90.02 = 16.2036 → 16.20.
    expect(calculateLineAmounts({ quantity: '3', unitPrice: '33.34', discountPercent: '10', itbisRate: '18' }))
      .toEqual({ subtotal: '100.02', discount: '10.00', itbis: '16.20', total: '106.22' })
  })

  it('paridad con InvoiceCalculator: los totales suman importes ya redondeados (2 × 0.05 al 18%)', () => {
    const line = { productId: 'p', quantity: '1', unitPrice: '0.05', discountPercent: '0', itbis: '18.00' }
    expect(previewTotals([line, line])).toMatchObject({ itbis: '0.02', total: '0.12' })
  })

  it('exento: ITBIS 0, igual que la tasa 0', () => {
    const exempt = previewLine({ productId: 'p', quantity: '2', unitPrice: '3250.00', discountPercent: '0', itbis: EXEMPT })
    expect(exempt).toEqual({ subtotal: '6500.00', discount: '0.00', itbis: '0.00', total: '6500.00' })
    expect(previewLine({ productId: 'p', quantity: '2', unitPrice: '3250.00', discountPercent: '0', itbis: '0.00' })).toEqual(exempt)
  })
})

describe('esquema', () => {
  it('una factura válida pasa', () => {
    expect(issuesOf(valid())).toEqual([])
  })

  it('vencimiento: obligatorio con crédito y no anterior a la emisión', () => {
    expect(issuesOf(valid({ paymentCondition: 'CREDIT' }))).toEqual([{ path: 'dueDate', message: DUE_DATE_REQUIRED }])
    expect(issuesOf(valid({ paymentCondition: 'CREDIT', dueDate: '2026-12-14' }))).toEqual([{ path: 'dueDate', message: DUE_BEFORE_ISSUE }])
    expect(issuesOf(valid({ paymentCondition: 'CREDIT', dueDate: '2026-12-15' }))).toEqual([])
  })

  it('vencimiento: con contado no se admite', () => {
    expect(issuesOf(valid({ paymentCondition: 'CASH', dueDate: '2027-01-14' }))).toEqual([{ path: 'dueDate', message: DUE_NOT_ALLOWED }])
  })

  it('crédito fiscal exige un cliente con RNC o cédula; consumidor final no', () => {
    expect(issuesOf(valid({ receiptType: 'CREDITO_FISCAL', customerTaxId: '' }))).toEqual([{ path: 'receiptType', message: TAX_ID_REQUIRED }])
    expect(issuesOf(valid({ receiptType: 'CREDITO_FISCAL' }))).toEqual([])
    expect(issuesOf(valid({ receiptType: 'CONSUMIDOR_FINAL', customerTaxId: '' }))).toEqual([])
  })

  it('líneas: al menos una; ITBIS solo de la lista o exento', () => {
    expect(issuesOf(valid({ lines: [] }))).toEqual([{ path: 'lines', message: LINES_MIN }])
    const line = { ...emptyInvoiceLine(EXEMPT), productId: 'p' }
    expect(issuesOf(valid({ lines: [line] }))).toEqual([])
    expect(issuesOf(valid({ lines: [{ ...line, itbis: '101' }] }))[0].path).toBe('lines.0.itbis')
  })
})

describe('payload', () => {
  const parse = (values: InvoiceFormValues) => invoiceSchema(2).parse(values)

  it('nunca lleva ncf ni el documento del cliente; con contado, sin dueDate', () => {
    const body = toInvoiceRequest(parse(valid()), 'ISSUED')
    expect(body).not.toHaveProperty('ncf')
    expect(body).not.toHaveProperty('customerTaxId')
    expect(body).not.toHaveProperty('dueDate')
    expect(body).toEqual({
      customerId: 'c1', receiptType: 'CONSUMIDOR_FINAL', paymentCondition: 'CASH', issueDate: '2026-12-15', status: 'ISSUED', paymentMethod: 'CASH',
      incomeType: 'OPERATIONS',
      lines: [{ productId: 'p1', quantity: '2', unitPrice: '100.00', discountPercent: '10.00', itbisRate: '18.00' }],
    })
  })

  it('propina y otros impuestos: solo si se marcan, y con un importe que facturar', () => {
    const taxes = { added: true, selectiveTax: '0.00', otherTaxes: '2.00', legalTip: '18.00' }
    expect(toInvoiceRequest(parse(valid({ taxes, incomeType: 'RENTAL' })), 'ISSUED')).toMatchObject({
      incomeType: 'RENTAL', taxes: { selectiveTax: '0.00', otherTaxes: '2.00', legalTip: '18.00' },
    })
    expect(toInvoiceRequest(parse(valid({ taxes: { ...taxes, added: false } })), 'ISSUED')).not.toHaveProperty('taxes')
    const free = [{ productId: 'p1', quantity: '2', unitPrice: '100.00', discountPercent: '100', itbis: '18.00' }]
    expect(issuesOf(valid({ taxes, lines: free }))).toEqual([{ path: 'taxes.added', message: TAXES_WITHOUT_NET }])
    expect(issuesOf(valid({ taxes: { ...taxes, added: false }, lines: free }))).toEqual([])
  })

  it('varias notas parciales acreditan exactamente los impuestos de la factura', () => {
    const taxes = { selectiveTax: '0.10', otherTaxes: '7.77', legalTip: '9.26' }
    const parts = ['0.00', '33.33', '66.66'].map((before) => creditedTaxes(taxes, before, before === '66.66' ? '33.34' : '33.33', '100.00'))
    for (const name of ['selectiveTax', 'otherTaxes', 'legalTip'] as const) expect(addMoney(...parts.map((p) => p[name]))).toBe(taxes[name])
    expect(creditedTaxes(taxes, '0.00', '0.00', '0.00')).toEqual(NO_ADDED_TAXES)
  })

  it('con crédito envía dueDate; exento como 0.00 + itbisExempt; cantidad y porcentajes normalizados', () => {
    const body = toInvoiceRequest(parse(valid({
      paymentCondition: 'CREDIT', dueDate: '2027-01-14', notes: 'Nota',
      lines: [{ productId: 'p1', quantity: '1.50', unitPrice: '10.00', discountPercent: '0', itbis: EXEMPT }],
    })), 'DRAFT')
    expect(body).toMatchObject({ dueDate: '2027-01-14', notes: 'Nota', status: 'DRAFT' })
    expect(body.lines).toEqual([{ productId: 'p1', quantity: '1.5', unitPrice: '10.00', discountPercent: '0.00', itbisRate: '0.00', itbisExempt: true }])
  })

  it('una línea exenta frente a una de tasa 0: solo la exenta lleva itbisExempt; descuento vacío se omite', () => {
    const body = toInvoiceRequest(parse(valid({
      lines: [
        { productId: 'p1', quantity: '1', unitPrice: '10.00', discountPercent: '', itbis: EXEMPT },
        { productId: 'p2', quantity: '1', unitPrice: '10.00', discountPercent: '', itbis: '0.00' },
      ],
    })), 'ISSUED')
    expect(body.lines).toEqual([
      { productId: 'p1', quantity: '1', unitPrice: '10.00', itbisRate: '0.00', itbisExempt: true },
      { productId: 'p2', quantity: '1', unitPrice: '10.00', itbisRate: '0.00' },
    ])
  })

  it('un borrador vuelve al formulario: exento, porcentaje sin ceros y vencimiento', () => {
    const detail = {
      customerId: 'c1', customerTaxId: null, receiptType: 'CONSUMIDOR_FINAL', paymentCondition: 'CREDIT', issueDate: '2026-12-01',
      dueDate: '2026-12-31', notes: null, incomeType: 'RENTAL', taxes: { ...NO_ADDED_TAXES, legalTip: '1.00' },
      lines: [{ productId: 'p1', quantity: '2', unitPrice: '5.00', discountPercent: '10.00', itbisRate: '0.00', itbisExempt: true }],
    } as unknown as InvoiceDetail
    expect(toInvoiceFormValues(detail, '18.00')).toEqual({
      customerId: 'c1', customerTaxId: '', receiptType: 'CONSUMIDOR_FINAL', paymentCondition: 'CREDIT', issueDate: '2026-12-01',
      dueDate: '2026-12-31', paymentMethod: 'CASH', paymentAccount: '', paymentReference: '', notes: '',
      incomeType: 'RENTAL', taxes: { ...NO_ADDED_TAXES, legalTip: '1.00', added: true },
      lines: [{ productId: 'p1', quantity: '2', unitPrice: '5.00', discountPercent: '10', itbis: EXEMPT }],
    })
  })
})

describe('valores propuestos', () => {
  it('vencimiento: emisión + defaultCreditTermDays de la configuración', () => {
    expect(proposeDueDate('2026-12-15', 45)).toBe('2027-01-29')
    expect(proposeDueDate('2026-12-15', 30)).toBe('2027-01-14')
  })

  it('ITBIS del producto: exento y gravado al 0 % se distinguen; sin tasa, el de la configuración', () => {
    expect(itbisOfProduct({ taxRate: '16.00', taxExempt: false }, '18.00')).toBe('16.00')
    expect(itbisOfProduct({ taxRate: '0.00', taxExempt: false }, '18.00')).toBe('0.00')
    expect(itbisOfProduct({ taxRate: '0.00', taxExempt: true }, '18.00')).toBe(EXEMPT)
    expect(itbisOfProduct({}, '18.00')).toBe('18.00')
  })
})

describe('desglose por tasa', () => {
  it('agrupa por tasa sin descuentos ni ITBIS; el 0 % y lo exento van aparte', () => {
    const line = (itbisRate: string, subtotal: string, discount = '0.00', itbisExempt = false) => ({ itbisRate, subtotal, discount, itbisExempt })
    expect(taxBreakdown([
      line('0.00', '5.00', '0.00', true), line('0.00', '7.00'), line('16.00', '10.00'), line('18.00', '100.00', '10.00'), line('18.00', '1.50'),
    ])).toEqual([
      { label: 'Gravado 18%', amount: '91.50' }, { label: 'Gravado 16%', amount: '10.00' },
      { label: 'Gravado 0%', amount: '7.00' }, { label: 'Exento', amount: '5.00' },
    ])
  })
})
