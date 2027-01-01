import { describe, expect, it } from 'vitest'
import { addDays, formatBusinessDate, toPurchaseFormValues, toPurchaseRequest, todayIso } from './mappers'
import {
  DUE_BEFORE_DOCUMENT, DUE_DATE_REQUIRED, emptyLine, LINES_MAX, LINES_MIN, MAX_LINES, NCF_MESSAGE, NCF_REQUIRED, purchaseFormDefaults,
  purchaseSchema, QUANTITY_MESSAGE, registrationIssues, type PurchaseFormValues,
} from '@/schemas/purchases'
import { natureOf } from './costType'
import { NO_TAXES, OVER_ITBIS, taxesFormValues, taxesOf } from './taxes'
import { calculateExpense, calculateLine, sumAmounts } from './totals'
import type { PurchaseDetail } from '@/types/purchases'

describe('totals', () => {
  const line = (quantity: string, unitCost: string, discountPercent = '0', itbisRate = '18.00') =>
    calculateLine({ quantity, unitCost, discountPercent, itbisRate })

  it('without floating point: 0.1 × 3 and 1.15 × 3 exact', () => {
    expect(line('3', '0.10', '0', '0').total).toBe('0.30')
    expect(line('3', '1.15', '0', '0').subtotal).toBe('3.45')
    // With `number`: 0.1 * 3 = 0.30000000000000004 and 1.005 * 100 = 100.49999999999999.
    expect(line('1', '1.01', '50', '0').discount).toBe('0.51')
  })

  it('rounds HALF_UP to 2 decimals on each line amount', () => {
    // 2.5 × 0.33 = 0.825 → 0.83; discount 10% = 0.083 → 0.08; ITBIS 18% of 0.75 = 0.135 → 0.14.
    expect(line('2.5', '0.33', '10')).toEqual({ subtotal: '0.83', discount: '0.08', itbis: '0.14', total: '0.89' })
  })

  it('the totals add up the already rounded amounts of each line', () => {
    const lines = [line('1', '0.05', '0', '18.00'), line('1', '0.05', '0', '18.00')]
    // ITBIS per line: 0.009 → 0.01; over the total (0.10 × 18%) it would be 0.02.
    expect(lines.map((l) => l.itbis)).toEqual(['0.01', '0.01'])
    expect(sumAmounts(lines)).toEqual({ subtotal: '0.10', discount: '0.00', itbis: '0.02', total: '0.12' })
  })

  it('100% discount: the line stays at 0, without ITBIS', () => {
    expect(line('4', '850.00', '100')).toEqual({ subtotal: '3400.00', discount: '3400.00', itbis: '0.00', total: '0.00' })
  })

  it('without ITBIS and with 16%', () => {
    expect(line('10', '250.00', '0', '0.00').total).toBe('2500.00')
    expect(line('10', '250.00', '0', '16.00').itbis).toBe('400.00')
  })

  it('decimal quantities', () => {
    expect(line('0.333', '3.00', '0', '0').subtotal).toBe('1.00')
    expect(line('1.5', '199.99', '5', '18.00')).toEqual({ subtotal: '299.99', discount: '15.00', itbis: '51.30', total: '336.29' })
  })

  it('large amounts without losing precision', () => {
    expect(line('1000', '9999999999.99', '0', '18.00').total).toBe('11799999999988.20')
  })

  it('expense: amount + ITBIS, without discount', () => {
    expect(calculateExpense({ amount: '8500.00', itbisRate: '18.00' })).toEqual(
      { subtotal: '8500.00', discount: '0.00', itbis: '1530.00', total: '10030.00' })
    expect(calculateExpense({ amount: '35000.00', itbisRate: '0.00' }).total).toBe('35000.00')
  })

  it('invalid or empty values count as 0 (the schema rejects them)', () => {
    expect(line('', 'abc', '').total).toBe('0.00')
    expect(sumAmounts([]).total).toBe('0.00')
  })
})

describe('schema', () => {
  const base = (changes: Partial<PurchaseFormValues> = {}): PurchaseFormValues => ({
    ...purchaseFormDefaults({ documentDate: '2026-12-01', itbisRate: '18.00' }),
    supplierId: 's1',
    lines: [{ ...emptyLine('18.00'), productId: 'p1', unitCost: '100.00' }],
    ...changes,
  })
  const errorsOf = (values: PurchaseFormValues, decimals = 2) => Object.fromEntries(
    (purchaseSchema(decimals).safeParse(values).error?.issues ?? []).map((i) => [i.path.join('.'), i.message]))

  it('valid purchase: only the purchase fields remain', () => {
    const result = purchaseSchema(2).safeParse(base({ assetCategory: 'VEHICLES' }))
    expect(result.success).toBe(true)
    expect(result.data).not.toHaveProperty('assetCategory')
    expect(result.data).not.toHaveProperty('expense')
    expect(result.data && 'lines' in result.data && result.data.lines[0]).not.toHaveProperty('description')
  })

  it('purchase: product required, quantity > 0 with the configured decimals, discount 0–100', () => {
    const errors = errorsOf(base({ lines: [{ ...emptyLine('18.00'), quantity: '0', discountPercent: '100.01' }] }))
    expect(errors['lines.0.productId']).toBe('Selecciona un producto')
    expect(errors['lines.0.quantity']).toBe(QUANTITY_MESSAGE)
    expect(errors['lines.0.discountPercent']).toBe('Debe estar entre 0 y 100, con hasta 2 decimales')
    expect(errorsOf(base({ lines: [{ ...emptyLine('18.00'), productId: 'p', quantity: '1.234' }] }))['lines.0.quantity'])
      .toBe('Debe tener como máximo 2 decimales')
    expect(errorsOf(base({ lines: [{ ...emptyLine('18.00'), productId: 'p', quantity: '1.5' }] }), 0)['lines.0.quantity'])
      .toBe('Debe ser un número entero')
    expect(errorsOf(base({ lines: [{ ...emptyLine('18.00'), productId: 'p', discountPercent: '100' }] }))).toEqual({})
  })

  it('registering requires NCF, cost greater than 0 and a date not in the future; the schema alone does not', () => {
    const issues = (changes: Partial<PurchaseFormValues>, today = '2026-12-01') =>
      registrationIssues(purchaseSchema(2).parse(base({ ncf: 'B0100000001', paymentAccount: 'c1', ...changes })), today)
    expect(issues({})).toEqual([])
    expect(issues({ paymentAccount: '' })).toEqual([{ path: 'paymentAccount', message: 'Es obligatorio' }])
    expect(issues({ paymentAccount: '', paymentCondition: 'CREDIT', dueDate: '2026-12-31' })).toEqual([])
    expect(issues({ ncf: '' })).toEqual([{ path: 'ncf', message: NCF_REQUIRED }])
    expect(issues({ ncf: '', receiptType: 'OTRO' })).toEqual([])
    expect(issues({}, '2026-11-30')).toEqual([{ path: 'documentDate', message: 'No puede ser posterior a hoy' }])
    expect(issues({ lines: [{ ...emptyLine('18.00'), productId: 'p', unitCost: '0.00' }] }))
      .toEqual([{ path: 'lines.0.unitCost', message: 'Debe ser mayor que 0' }])
    expect(issues({ type: 'EXPENSE', expense: { category: 'RENT', concept: 'Local', amount: '0.00', itbisRate: '18.00' } }))
      .toEqual([{ path: 'expense.amount', message: 'Debe ser mayor que 0' }])
  })

  it('between 1 and 200 lines', () => {
    expect(errorsOf(base({ lines: [] })).lines).toBe(LINES_MIN)
    const many = Array.from({ length: MAX_LINES + 1 }, () => ({ ...emptyLine('18.00'), productId: 'p' }))
    expect(errorsOf(base({ lines: many })).lines).toBe(LINES_MAX)
    expect(errorsOf(base({ lines: many.slice(0, MAX_LINES) }))).toEqual({})
  })

  it('asset: description required, without product', () => {
    const errors = errorsOf(base({ type: 'ASSET', lines: [emptyLine('18.00')] }))
    expect(errors['lines.0.description']).toBe('Es obligatorio')
    expect(errors['lines.0.productId']).toBeUndefined()
    const ok = purchaseSchema(2).safeParse(base({ type: 'ASSET', lines: [{ ...emptyLine('18.00'), description: 'Silla', productId: 'x' }] }))
    expect(ok.success && 'assetCategory' in ok.data && ok.data.assetCategory).toBe('IT_EQUIPMENT')
    expect(ok.data && 'lines' in ok.data && ok.data.lines[0]).not.toHaveProperty('productId')
  })

  it('expense: concept required; the lines are ignored', () => {
    const values = base({ type: 'EXPENSE', lines: [] })
    expect(errorsOf(values)['expense.concept']).toBe('Es obligatorio')
    const ok = purchaseSchema(2).safeParse({ ...values, expense: { ...values.expense, concept: 'Luz', amount: '10.00' } })
    expect(ok.success).toBe(true)
    expect(ok.data).not.toHaveProperty('lines')
  })

  it('services: part of the amount without ITBIS, and greater than 0 on registering', () => {
    const expense = { category: 'OTHER', concept: 'Reparación', amount: '1000.00', itbisRate: '18.00' } as const
    const both = (servicesAmount: string) => base({ type: 'EXPENSE', expense, nature: 'BOTH', servicesAmount, ncf: 'B0100000001', paymentAccount: 'c1' })
    expect(errorsOf(both('1000.01')).servicesAmount).toBe('No puede superar el importe sin ITBIS')
    expect(errorsOf(both('1000.00'))).toEqual({})
    expect(registrationIssues(purchaseSchema(2).parse(both('0.00')), '2026-12-01')).toEqual([{ path: 'servicesAmount', message: 'Debe ser mayor que 0' }])
    // What was typed and no longer applies does not get in the way.
    expect(errorsOf({ ...both('5000.00'), nature: 'GOODS' })).toEqual({})
  })

  it('ITBIS: up to 18, with any effective rate', () => {
    const rate = (itbisRate: string) => errorsOf(base({ lines: [{ ...emptyLine(itbisRate), productId: 'p' }] }))['lines.0.itbisRate']
    expect(rate('1.80')).toBeUndefined()
    expect(rate('18.01')).toBe('Debe estar entre 0 y 18, con hasta 2 decimales')
  })

  it('the parts of the ITBIS do not exceed the invoiced one; what is hidden does not count', () => {
    const split = { ...taxesFormValues(), itbisUse: 'SPLIT' as const, itbisToCost: '10.00', itbisProportional: '8.01' }
    expect(errorsOf(base({ taxes: split }))).toEqual({ 'taxes.itbisToCost': OVER_ITBIS })
    expect(errorsOf(base({ taxes: { ...split, itbisProportional: '8.00' } }))).toEqual({})
    expect(errorsOf(base({ taxes: { ...split, itbisUse: 'ADVANCE' } }))).toEqual({})
  })

  it('due date required with credit and not before the document date', () => {
    expect(errorsOf(base({ paymentCondition: 'CREDIT' })).dueDate).toBe(DUE_DATE_REQUIRED)
    expect(errorsOf(base({ paymentCondition: 'CREDIT', dueDate: '2026-11-30' })).dueDate).toBe(DUE_BEFORE_DOCUMENT)
    expect(errorsOf(base({ paymentCondition: 'CREDIT', dueDate: '2026-12-01' }))).toEqual({})
    expect(errorsOf(base({ paymentCondition: 'CREDIT', dueDate: '2026-02-30' })).dueDate).toBe('Debe ser una fecha válida')
    // In cash it does not matter.
    expect(errorsOf(base({ paymentCondition: 'CASH', dueDate: '2020-01-01' }))).toEqual({})
  })

  it('NCF: B + 2 + 8 or E + 2 + 10; with "Otro / No aplica" it is not validated', () => {
    for (const ncf of ['B0100000001', 'b0100000001', 'E310000000001', '']) expect(errorsOf(base({ ncf })).ncf).toBeUndefined()
    for (const ncf of ['B010000001', 'B01000000012', 'E31000000001', 'A0100000001', 'B0A00000001']) {
      expect(errorsOf(base({ ncf })).ncf).toBe(NCF_MESSAGE)
    }
    expect(errorsOf(base({ ncf: 'cualquier cosa', receiptType: 'OTRO' }))).toEqual({})
  })
})

describe('mappers', () => {
  it('to the server: only what belongs to the type, rates with 2 decimals, no NCF with "Otro" and no due date with cash', () => {
    const parsed = purchaseSchema(2).parse({
      ...purchaseFormDefaults({ documentDate: '2026-12-01', itbisRate: '18.00' }),
      supplierId: 's1', receiptType: 'OTRO', ncf: 'B0100000001', dueDate: '2026-12-31', warehouse: ' ',
      lines: [{ ...emptyLine('18.00'), productId: 'p1', quantity: '2.50', discountPercent: '10' }],
    })
    expect(toPurchaseRequest(parsed, 'DRAFT')).toEqual({
      type: 'PURCHASE', supplierId: 's1', documentDate: '2026-12-01', receiptType: 'OTRO', paymentCondition: 'CASH', status: 'DRAFT', paymentMethod: 'CASH',
      receptionStatus: 'PENDING', costType: 'COST_OF_SALES',
      lines: [{ productId: 'p1', quantity: '2.5', unitCost: '0.00', discountPercent: '10.00', itbisRate: '18.00' }],
    })
  })

  it('an empty discount is not sent', () => {
    const parsed = purchaseSchema(2).parse({
      ...purchaseFormDefaults({ documentDate: '2026-12-01', itbisRate: '18.00' }),
      supplierId: 's1', lines: [{ ...emptyLine('18.00'), productId: 'p1' }],
    })
    if (parsed.type !== 'PURCHASE') throw new Error('expected a purchase')
    const body = toPurchaseRequest({ ...parsed, lines: parsed.lines.map((l) => ({ ...l, discountPercent: '' })) }, 'DRAFT')
    expect(body.type === 'PURCHASE' && 'discountPercent' in body.lines[0]).toBe(false)
  })

  it('from the server: an expense leaves the lines with their initial values', () => {
    const detail = {
      type: 'EXPENSE', supplierId: 's', documentDate: '2026-12-01', supplierInvoiceNumber: null, receiptType: 'CONSUMO', ncf: null,
      paymentCondition: 'CASH', dueDate: null, notes: null, lines: [], receptionStatus: null, warehouse: null, assetCategory: null,
      expense: { category: 'RENT', concept: 'Local', amount: '100.00', itbisRate: '0.00', itbis: '0.00', total: '100.00' },
      costType: 'LEASES', goodsAmount: '40.00', servicesAmount: '60.00',
    } as unknown as PurchaseDetail
    const values = toPurchaseFormValues(detail, '18.00')
    expect(values.expense).toEqual({ category: 'RENT', concept: 'Local', amount: '100.00', itbisRate: '0.00' })
    expect(values.lines).toEqual([emptyLine('18.00')])
    expect(values).toMatchObject({ costType: 'LEASES', nature: 'BOTH', servicesAmount: '60.00' })
  })

  it('goods and services: the amount that is services is sent', () => {
    const expense = { category: 'MAINTENANCE', concept: 'Reparación con piezas', amount: '1000.00', itbisRate: '18.00' } as const
    const send = (changes: Partial<PurchaseFormValues>) => toPurchaseRequest(purchaseSchema(2).parse({
      ...purchaseFormDefaults({ documentDate: '2026-12-01', itbisRate: '18.00', type: 'EXPENSE' }), supplierId: 's1', expense, ...changes,
    }), 'DRAFT')
    expect(send({})).toMatchObject({ servicesAmount: '1000.00', costType: 'WORK_SUPPLIES_SERVICES' })
    expect(send({ nature: 'GOODS' })).toMatchObject({ servicesAmount: '0.00' })
    expect(send({ nature: 'BOTH', servicesAmount: '700.00' })).toMatchObject({ servicesAmount: '700.00' })
    expect(send({ type: 'ASSET', nature: 'SERVICES', lines: [{ ...emptyLine('18.00'), description: 'Instalación', unitCost: '100.00', discountPercent: '10' }] }))
      .toMatchObject({ servicesAmount: '90.00' })
  })

  it('other taxes: the use of the ITBIS decides the amounts and comes back from them', () => {
    const form = { ...taxesFormValues(), legalTip: '50.00' }
    expect(taxesOf(form, '18.00')).toEqual(NO_TAXES)
    const cost = taxesOf({ ...form, added: true, itbisUse: 'COST' }, '18.00')
    expect(cost).toEqual({ ...NO_TAXES, legalTip: '50.00', itbisToCost: '18.00' })
    expect(taxesFormValues(cost, '18.00')).toMatchObject({ added: true, itbisUse: 'COST' })
    expect(taxesFormValues({ ...NO_TAXES, itbisProportional: '18.00' }, '18.00')).toMatchObject({ added: false, itbisUse: 'PROPORTIONAL' })
    expect(taxesFormValues({ ...NO_TAXES, itbisToCost: '5.00' }, '18.00').itbisUse).toBe('SPLIT')
    expect(taxesFormValues(NO_TAXES, '0.00').itbisUse).toBe('ADVANCE')
  })

  it('what was saved comes back as goods, services or both', () => {
    expect(natureOf('EXPENSE', '0.00', '10.00')).toBe('SERVICES')
    expect(natureOf('EXPENSE', '10.00', '0.00')).toBe('GOODS')
    expect(natureOf('ASSET', '5.00', '5.00')).toBe('BOTH')
    expect(natureOf('EXPENSE', '0.00', '0.00')).toBe('SERVICES')
    expect(natureOf('ASSET', '0.00', '0.00')).toBe('GOODS')
  })

  it('business dates in Santo Domingo', () => {
    // 2026-12-20 02:00 UTC = December 19, 22:00 in Santo Domingo.
    expect(todayIso(new Date('2026-12-20T02:00:00Z'))).toBe('2026-12-19')
    expect(addDays('2026-12-15', 30)).toBe('2027-01-14')
    expect(addDays('2028-02-28', 1)).toBe('2028-02-29')
    expect(formatBusinessDate('2026-12-05')).toBe('05/12/2026')
  })
})
