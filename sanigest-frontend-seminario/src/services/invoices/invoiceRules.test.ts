import { describe, expect, it } from 'vitest'
import { calculateLine } from '@/services/purchases/purchaseTotals'
import { NO_ADDED_TAXES } from '@/services/shared-ledger/addedTaxes'
import { addMoney, calculateLineAmounts } from '@/shared/lib/decimal'
import { creditedTaxes } from './creditNotes'
import { itbisOfProduct, previewLine, previewTotals, proposeDueDate, toInvoiceFormValues, toInvoiceRequest } from './invoiceMappers'
import {
  DUE_BEFORE_ISSUE, DUE_DATE_REQUIRED, DUE_NOT_ALLOWED, emptyInvoiceLine, EXEMPT, invoiceFormDefaults, invoiceSchema, LINES_MIN,
  TAX_ID_REQUIRED, TAXES_WITHOUT_NET, type InvoiceFormValues,
} from '@/schemas/invoices'
import type { InvoiceDetail } from '@/types/invoices'
import { taxBreakdown } from './taxBreakdown'

const createValidValues = (changes: Partial<InvoiceFormValues> = {}): InvoiceFormValues => ({
  ...invoiceFormDefaults({ issueDate: '2026-12-15', itbisRate: '18.00' }),
  customerId: 'c1', customerTaxId: '101000013',
  lines: [{ productId: 'p1', quantity: '2', unitPrice: '100.00', discountPercent: '10', itbis: '18.00' }],
  ...changes,
})
const issuesOf = (values: InvoiceFormValues) =>
  (invoiceSchema(2).safeParse(values).error?.issues ?? []).map((issue) => ({ path: issue.path.join('.'), message: issue.message }))

describe('calculation: same rule as purchases', () => {
  const cases = [
    { quantity: '2.5', price: '0.33', discountPercent: '10', itbisRate: '18.00' },
    { quantity: '3', price: '1.15', discountPercent: '0', itbisRate: '16.00' },
    { quantity: '1.0005', price: '99999.99', discountPercent: '12.5', itbisRate: '18.00' },
  ]

  it.each(cases)('$quantity × $price with $discountPercent% and ITBIS $itbisRate gives the same as a purchase', (current) => {
    const invoice = calculateLineAmounts({ quantity: current.quantity, unitPrice: current.price, discountPercent: current.discountPercent, itbisRate: current.itbisRate })
    expect(invoice).toEqual(calculateLine({ quantity: current.quantity, unitCost: current.price, discountPercent: current.discountPercent, itbisRate: current.itbisRate }))
  })

  it('price: HALF_UP per line, and the totals add up what is already rounded', () => {
    // 2.5 × 0.33 = 0.825 → 0.83; discount 10% = 0.083 → 0.08; ITBIS 18% of 0.75 = 0.135 → 0.14.
    expect(previewLine({ productId: 'p', quantity: '2.5', unitPrice: '0.33', discountPercent: '10', itbis: '18.00' }))
      .toEqual({ subtotal: '0.83', discount: '0.08', itbis: '0.14', total: '0.89' })
    const line = { productId: 'p', quantity: '1', unitPrice: '0.05', discountPercent: '0', itbis: '18.00' }
    expect(previewTotals([line, line])).toEqual({ subtotal: '0.10', discount: '0.00', itbis: '0.02', total: '0.12' })
  })

  it('100% discount: no base, no ITBIS, total 0', () => {
    expect(previewLine({ productId: 'p', quantity: '3', unitPrice: '1250.00', discountPercent: '100', itbis: '18.00' }))
      .toEqual({ subtotal: '3750.00', discount: '3750.00', itbis: '0.00', total: '0.00' })
  })

  // Rule of InvoiceCalculator (billing-service). Its first vector (3 × 33.335) uses a price with 3 decimals that the
  // API rejects (`unitPrice` ≤ 2): here the equivalent with valid data.
  it('parity with InvoiceCalculator: HALF_UP (not HALF_EVEN) per line', () => {
    // 0.5 × 0.01 = 0.005 → 0.01; 10% of 0.01 = 0.001 → 0.00; 18% of 0.01 = 0.0018 → 0.00.
    expect(calculateLineAmounts({ quantity: '0.5', unitPrice: '0.01', discountPercent: '10', itbisRate: '18' }))
      .toEqual({ subtotal: '0.01', discount: '0.00', itbis: '0.00', total: '0.01' })
    // 3 × 33.34 = 100.02; 10% = 10.002 → 10.00; 18% of 90.02 = 16.2036 → 16.20.
    expect(calculateLineAmounts({ quantity: '3', unitPrice: '33.34', discountPercent: '10', itbisRate: '18' }))
      .toEqual({ subtotal: '100.02', discount: '10.00', itbis: '16.20', total: '106.22' })
  })

  it('parity with InvoiceCalculator: the totals add up already rounded amounts (2 × 0.05 at 18%)', () => {
    const line = { productId: 'p', quantity: '1', unitPrice: '0.05', discountPercent: '0', itbis: '18.00' }
    expect(previewTotals([line, line])).toMatchObject({ itbis: '0.02', total: '0.12' })
  })

  it('exempt: ITBIS 0, same as rate 0', () => {
    const exempt = previewLine({ productId: 'p', quantity: '2', unitPrice: '3250.00', discountPercent: '0', itbis: EXEMPT })
    expect(exempt).toEqual({ subtotal: '6500.00', discount: '0.00', itbis: '0.00', total: '6500.00' })
    expect(previewLine({ productId: 'p', quantity: '2', unitPrice: '3250.00', discountPercent: '0', itbis: '0.00' })).toEqual(exempt)
  })
})

describe('schema', () => {
  it('a valid invoice passes', () => {
    expect(issuesOf(createValidValues())).toEqual([])
  })

  it('due date: required with credit and not before the issue date', () => {
    expect(issuesOf(createValidValues({ paymentCondition: 'CREDIT' }))).toEqual([{ path: 'dueDate', message: DUE_DATE_REQUIRED }])
    expect(issuesOf(createValidValues({ paymentCondition: 'CREDIT', dueDate: '2026-12-14' }))).toEqual([{ path: 'dueDate', message: DUE_BEFORE_ISSUE }])
    expect(issuesOf(createValidValues({ paymentCondition: 'CREDIT', dueDate: '2026-12-15' }))).toEqual([])
  })

  it('due date: not allowed with cash', () => {
    expect(issuesOf(createValidValues({ paymentCondition: 'CASH', dueDate: '2027-01-14' }))).toEqual([{ path: 'dueDate', message: DUE_NOT_ALLOWED }])
  })

  it('the tax credit receipt requires a customer with an RNC or cédula; final consumer does not', () => {
    expect(issuesOf(createValidValues({ receiptType: 'CREDITO_FISCAL', customerTaxId: '' }))).toEqual([{ path: 'receiptType', message: TAX_ID_REQUIRED }])
    expect(issuesOf(createValidValues({ receiptType: 'CREDITO_FISCAL' }))).toEqual([])
    expect(issuesOf(createValidValues({ receiptType: 'CONSUMIDOR_FINAL', customerTaxId: '' }))).toEqual([])
  })

  it('lines: at least one; ITBIS only from the list or exempt', () => {
    expect(issuesOf(createValidValues({ lines: [] }))).toEqual([{ path: 'lines', message: LINES_MIN }])
    const line = { ...emptyInvoiceLine(EXEMPT), productId: 'p' }
    expect(issuesOf(createValidValues({ lines: [line] }))).toEqual([])
    expect(issuesOf(createValidValues({ lines: [{ ...line, itbis: '101' }] }))[0].path).toBe('lines.0.itbis')
  })
})

describe('payload', () => {
  const parseValues = (values: InvoiceFormValues) => invoiceSchema(2).parse(values)

  it("never carries ncf or the customer's document; with cash, no dueDate", () => {
    const body = toInvoiceRequest(parseValues(createValidValues()), 'ISSUED')
    expect(body).not.toHaveProperty('ncf')
    expect(body).not.toHaveProperty('customerTaxId')
    expect(body).not.toHaveProperty('dueDate')
    expect(body).toEqual({
      customerId: 'c1', receiptType: 'CONSUMIDOR_FINAL', paymentCondition: 'CASH', issueDate: '2026-12-15', status: 'ISSUED', paymentMethod: 'CASH',
      incomeType: 'OPERATIONS',
      lines: [{ productId: 'p1', quantity: '2', unitPrice: '100.00', discountPercent: '10.00', itbisRate: '18.00' }],
    })
  })

  it('tip and other taxes: only if ticked, and with an amount to invoice', () => {
    const taxes = { added: true, selectiveTax: '0.00', otherTaxes: '2.00', legalTip: '18.00' }
    expect(toInvoiceRequest(parseValues(createValidValues({ taxes, incomeType: 'RENTAL' })), 'ISSUED')).toMatchObject({
      incomeType: 'RENTAL', taxes: { selectiveTax: '0.00', otherTaxes: '2.00', legalTip: '18.00' },
    })
    expect(toInvoiceRequest(parseValues(createValidValues({ taxes: { ...taxes, added: false } })), 'ISSUED')).not.toHaveProperty('taxes')
    const free = [{ productId: 'p1', quantity: '2', unitPrice: '100.00', discountPercent: '100', itbis: '18.00' }]
    expect(issuesOf(createValidValues({ taxes, lines: free }))).toEqual([{ path: 'taxes.added', message: TAXES_WITHOUT_NET }])
    expect(issuesOf(createValidValues({ taxes: { ...taxes, added: false }, lines: free }))).toEqual([])
  })

  it("several partial notes credit exactly the invoice's taxes", () => {
    const taxes = { selectiveTax: '0.10', otherTaxes: '7.77', legalTip: '9.26' }
    const parts = ['0.00', '33.33', '66.66'].map((before) => creditedTaxes(taxes, before, before === '66.66' ? '33.34' : '33.33', '100.00'))
    for (const name of ['selectiveTax', 'otherTaxes', 'legalTip'] as const) expect(addMoney(...parts.map((part) => part[name]))).toBe(taxes[name])
    expect(creditedTaxes(taxes, '0.00', '0.00', '0.00')).toEqual(NO_ADDED_TAXES)
  })

  it('with credit it sends dueDate; exempt as 0.00 + itbisExempt; quantity and percentages normalized', () => {
    const body = toInvoiceRequest(parseValues(createValidValues({
      paymentCondition: 'CREDIT', dueDate: '2027-01-14', notes: 'Nota',
      lines: [{ productId: 'p1', quantity: '1.50', unitPrice: '10.00', discountPercent: '0', itbis: EXEMPT }],
    })), 'DRAFT')
    expect(body).toMatchObject({ dueDate: '2027-01-14', notes: 'Nota', status: 'DRAFT' })
    expect(body.lines).toEqual([{ productId: 'p1', quantity: '1.5', unitPrice: '10.00', discountPercent: '0.00', itbisRate: '0.00', itbisExempt: true }])
  })

  it('an exempt line versus one at rate 0: only the exempt one carries itbisExempt; an empty discount is omitted', () => {
    const body = toInvoiceRequest(parseValues(createValidValues({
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

  it('a draft goes back to the form: exempt, percentage without trailing zeros and due date', () => {
    const detail = {
      customerId: 'c1', customerTaxId: null, receiptType: 'CONSUMIDOR_FINAL', paymentCondition: 'CREDIT', issueDate: '2026-12-01',
      dueDate: '2026-12-31', notes: null, incomeType: 'RENTAL', taxes: { ...NO_ADDED_TAXES, legalTip: '1.00' },
      lines: [{ productId: 'p1', quantity: '2', unitPrice: '5.00', discountPercent: '10.00', itbisRate: '0.00', itbisExempt: true, serials: [] }],
    } as unknown as InvoiceDetail
    expect(toInvoiceFormValues(detail, '18.00')).toEqual({
      customerId: 'c1', customerTaxId: '', receiptType: 'CONSUMIDOR_FINAL', paymentCondition: 'CREDIT', issueDate: '2026-12-01',
      dueDate: '2026-12-31', paymentMethod: 'CASH', paymentAccount: '', paymentReference: '', notes: '',
      incomeType: 'RENTAL', taxes: { ...NO_ADDED_TAXES, legalTip: '1.00', added: true }, warehouseId: '',
      lines: [{ productId: 'p1', quantity: '2', unitPrice: '5.00', discountPercent: '10', itbis: EXEMPT }],
    })
  })
})

describe('proposed values', () => {
  it('due date: issue date + defaultCreditTermDays from the settings', () => {
    expect(proposeDueDate('2026-12-15', 45)).toBe('2027-01-29')
    expect(proposeDueDate('2026-12-15', 30)).toBe('2027-01-14')
  })

  it('product ITBIS: exempt and taxed at 0 % are told apart; without a rate, the one from the settings', () => {
    expect(itbisOfProduct({ taxRate: '16.00', taxExempt: false }, '18.00')).toBe('16.00')
    expect(itbisOfProduct({ taxRate: '0.00', taxExempt: false }, '18.00')).toBe('0.00')
    expect(itbisOfProduct({ taxRate: '0.00', taxExempt: true }, '18.00')).toBe(EXEMPT)
    expect(itbisOfProduct({}, '18.00')).toBe('18.00')
  })
})

describe('breakdown by rate', () => {
  it('groups by rate without discounts or ITBIS; 0 % and exempt go separately', () => {
    const createLine = (itbisRate: string, subtotal: string, discount = '0.00', itbisExempt = false) => ({ itbisRate, subtotal, discount, itbisExempt })
    expect(taxBreakdown([
      createLine('0.00', '5.00', '0.00', true), createLine('0.00', '7.00'), createLine('16.00', '10.00'), createLine('18.00', '100.00', '10.00'), createLine('18.00', '1.50'),
    ])).toEqual([
      { label: 'Gravado 18%', amount: '91.50' }, { label: 'Gravado 16%', amount: '10.00' },
      { label: 'Gravado 0%', amount: '7.00' }, { label: 'Exento', amount: '5.00' },
    ])
  })
})
