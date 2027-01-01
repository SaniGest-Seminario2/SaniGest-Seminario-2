import { describe, expect, it, vi } from 'vitest'
import { customerImport, CUSTOMER_COLUMNS } from '@/services/customers/customerImport'
import type { ProductCatalog } from '@/services/products/categories'
import { ONLY_PRODUCT, productImport, PRODUCT_COLUMNS } from '@/services/products/productImport'
import { PAYABLE_COLUMNS, payableImport } from '@/services/payables/payableImport'
import { CUSTOMER_REQUIRED, RECEIVABLE_COLUMNS, receivableImport } from '@/services/receivables/receivableImport'
import { DATE_IN_FUTURE, DUE_BEFORE_DATE, ITBIS_OVER_BALANCE, NOT_AN_AMOUNT, POSITIVE } from '@/services/shared-ledger/openingBalance'
import { ONLY_CREDIT, SUPPLIER_COLUMNS, supplierImport } from '@/services/suppliers/supplierImport'
import { AMBIGUOUS_AMOUNT, dateOf, INVALID_DATE } from './cellValues'
import { importRows, type CheckedRow } from './importFile'
import { EMPTY_FILE, normalizeForMatching, missingColumns, readContent, templateSheets } from './importColumns'

const SYSTEM = { companyId: 1, name: null, parentId: null, active: true, version: 0 }
const CATALOG: ProductCatalog = {
  categories: [{ ...SYSTEM, id: 'tech', systemCode: 'TECHNOLOGY', kind: 'PRODUCT' }, { ...SYSTEM, id: 'other', systemCode: 'OTHER', kind: 'BOTH' },
    { ...SYSTEM, id: 'printing', systemCode: null, name: 'Impresión', parentId: 'tech', kind: 'PRODUCT' }],
  brands: [{ id: 'hp', companyId: 1, name: 'HP', active: true, version: 0 }],
}
const createSheetRows = (...rows: string[][]) => rows.map((cells, index) => ({ number: index + 1, cells }))
const createCustomer = (cells: Record<string, string>) => {
  const { rows: [{ values }] } = readContent(createSheetRows(Object.keys(cells), Object.values(cells)), CUSTOMER_COLUMNS)
  return customerImport.parse(values)
}
const createProduct = (cells: Record<string, string>) => {
  const { rows: [{ values }] } = readContent(createSheetRows(Object.keys(cells), Object.values(cells)), PRODUCT_COLUMNS)
  return productImport(2, CATALOG).parse(values)
}

describe('columns', () => {
  it('recognizes the headers without accents, uppercase or clarifications, below a title', () => {
    expect(normalizeForMatching('  Código (SKU) * ')).toBe('codigo')
    const content = readContent(createSheetRows(['Listado 2026'], ['CEDULA/RNC', 'Zona', 'nombre'], ['1', 'Norte', 'Ana']), CUSTOMER_COLUMNS)
    expect(content.ignored).toEqual(['Zona'])
    expect(content.rows).toHaveLength(1)
    expect(content.rows[0]).toMatchObject({ number: 3, values: { fullName: 'Ana', taxId: '1', email: '' } })
  })

  it('explains what is missing', () => {
    expect(() => readContent(createSheetRows(['Nombre'], ['Tinta']), PRODUCT_COLUMNS)).toThrow(missingColumns(['Precio sin ITBIS']))
    expect(() => readContent([], CUSTOMER_COLUMNS)).toThrow(missingColumns(['Nombre o razón social']))
    expect(() => readContent(createSheetRows(['Nombre']), CUSTOMER_COLUMNS)).toThrow(EMPTY_FILE)
  })

  it('warns about a value that is not in the list', () => {
    const { rows: [row] } = readContent(createSheetRows(['Nombre', 'Condición de pago'], ['Ana', 'Fiado']), CUSTOMER_COLUMNS)
    expect(row.errors).toEqual({ paymentTerm: '«Fiado» no es válido. Usa: Contado, Crédito, Ambas' })
  })

  it.each([
    ['customers', CUSTOMER_COLUMNS], ['suppliers', SUPPLIER_COLUMNS], ['products', PRODUCT_COLUMNS], ['receivable balances', RECEIVABLE_COLUMNS], ['payable balances', PAYABLE_COLUMNS],
  ] as const)('the %s template can be read back and fits in the Excel lists', (_name, columns) => {
    const [first, help] = templateSheets('Hoja', columns)
    const headers = first.columns.map((column) => column.header)
    const example = help.rows?.map((row) => row[3]) ?? []
    const content = readContent(createSheetRows(headers, example), columns as unknown as typeof CUSTOMER_COLUMNS)
    expect(content.ignored).toEqual([])
    expect(content.rows[0].errors).toEqual({})
    for (const { options } of first.columns) {
      expect(options?.join(',').length ?? 0).toBeLessThanOrEqual(255)
      expect(options?.some((option) => option.includes(',')) ?? false).toBe(false)
    }
  })
})

describe('customers', () => {
  it("the template's example is a valid customer", () => {
    expect(createCustomer(Object.fromEntries(CUSTOMER_COLUMNS.map((importColumn) => [importColumn.header, importColumn.example])))).toMatchObject({
      request: { customerType: 'LEGAL_ENTITY', taxId: '401007551', fiscalReceiptType: 'TAX_CREDIT', paymentTerm: 'CREDIT', category: 'WHOLESALE' },
    })
  })

  it('infers the type and restores the zeros Excel strips from the cédula', () => {
    expect(createCustomer({ Nombre: 'Ana', Cédula: '113918205' })).toMatchObject({ request: { customerType: 'INDIVIDUAL', taxId: '00113918205' } })
    expect(createCustomer({ Nombre: 'X SRL', RNC: '401007551' })).toMatchObject({ request: { customerType: 'LEGAL_ENTITY', taxId: '401007551' } })
    expect(createCustomer({ Nombre: 'Ana' })).toMatchObject({ request: { customerType: 'INDIVIDUAL', country: 'DO', status: 'ACTIVE' } })
    expect(createCustomer({ Nombre: 'Ana', País: 'haiti' })).toMatchObject({ request: { country: 'HT' } })
    expect(createCustomer({ Nombre: 'Ana', País: 'Rep. Dom.' })).toMatchObject({ errors: { country: 'País no reconocido' } })
  })

  it('applies the creation rules', () => {
    expect(createCustomer({ Nombre: 'Ana', 'Condición de pago': 'Crédito', Comprobante: 'B01', RNC: '' }))
      .toEqual({ errors: { primaryPhone: expect.any(String), taxId: expect.any(String) } })
    expect(createCustomer({ Nombre: '', RNC: '123' })).toEqual({ errors: { fullName: 'Es obligatorio', taxId: expect.any(String) } })
  })
})

describe('suppliers', () => {
  const createSupplier = (cells: Record<string, string>) => {
    const { rows: [{ values, errors }] } = readContent(createSheetRows(Object.keys(cells), Object.values(cells)), SUPPLIER_COLUMNS)
    expect(errors).toEqual({})
    return supplierImport.parse(values)
  }

  it("the template's example is a valid supplier", () => {
    expect(createSupplier(Object.fromEntries(SUPPLIER_COLUMNS.map((importColumn) => [importColumn.header, importColumn.example])))).toMatchObject({
      request: { taxId: '401007551', supplyType: 'PRODUCTS', category: 'MATERIALS_AND_SUPPLIES', paymentTerm: 'CREDIT', creditTermDays: 30 },
    })
  })

  it('the name and the document are enough, with the zeros Excel strips from the cédula', () => {
    expect(createSupplier({ Suplidor: 'Ana', Cédula: '113918205' })).toEqual({
      request: { name: 'Ana', taxId: '00113918205', supplyType: 'BOTH', category: 'OTHER', paymentTerm: 'CASH', status: 'ACTIVE' },
    })
  })

  it('applies the creation rules', () => {
    expect(createSupplier({ Nombre: 'Ana', RNC: '' })).toEqual({ errors: { taxId: 'Es obligatorio' } })
    expect(createSupplier({ Nombre: 'Ana', RNC: '401007551', Condición: 'Crédito', Plazo: '' }))
      .toEqual({ errors: { creditTermDays: expect.any(String), phone: expect.any(String) } })
    expect(createSupplier({ Nombre: 'Ana', RNC: '401007551', Plazo: '30' })).toEqual({ errors: { creditTermDays: ONLY_CREDIT } })
  })
})

describe('opening balances', () => {
  const createReceivable = (cells: Record<string, string>) => {
    const { rows: [{ values }] } = readContent(createSheetRows(Object.keys(cells), Object.values(cells)), RECEIVABLE_COLUMNS)
    return receivableImport.parse(values)
  }
  const createPayable = (cells: Record<string, string>) => {
    const { rows: [{ values }] } = readContent(createSheetRows(Object.keys(cells), Object.values(cells)), PAYABLE_COLUMNS)
    return payableImport.parse(values)
  }
  const base = { Cliente: 'Ana', Factura: 'A-1', Fecha: '05/03/2024', Vencimiento: '', Saldo: '100', ITBIS: '' }

  it.each([
    ['45356', '2024-03-05'], ['45356.75', '2024-03-05'], ['5/3/2024', '2024-03-05'], ['05-03-24', '2024-03-05'], ['5.3.2024', '2024-03-05'],
    ['2024-03-05', '2024-03-05'], ['2024-03-05T00:00:00', '2024-03-05'], ['29/02/2024', '2024-02-29'],
    ['29/02/2023', null], ['03/25/2024', null], ['100', null], ['99999', null], ['marzo', null], ['', null],
  ])('the date %j is read as %s', (text, expected) => {
    expect(dateOf(text)).toBe(expected)
  })

  it('the examples in the templates are valid', () => {
    vi.useFakeTimers({ now: new Date('2026-12-26T16:00:00Z') })
    expect(createReceivable(Object.fromEntries(RECEIVABLE_COLUMNS.map((importColumn) => [importColumn.header, importColumn.example])))).toEqual({
      request: {
        customerTaxId: '401007551', customerName: 'Distribuidora La Económica SRL', number: '2026-0415', issueDate: '2026-11-15',
        dueDate: '2026-12-15', balance: '11800.00', itbis: '1800.00',
      },
    })
    expect(createPayable(Object.fromEntries(PAYABLE_COLUMNS.map((importColumn) => [importColumn.header, importColumn.example])))).toMatchObject({
      request: { supplierTaxId: '401007551', type: 'EXPENSE', documentDate: '2026-11-15' },
    })
    vi.useRealTimers()
  })

  it('the name or the document is enough; optional values go as null', () => {
    expect(createReceivable(base)).toEqual({
      request: { customerTaxId: null, customerName: 'Ana', number: 'A-1', issueDate: '2024-03-05', dueDate: null, balance: '100.00', itbis: null },
    })
    expect(createReceivable({ ...base, Cliente: '', RNC: '113918205' })).toMatchObject({ request: { customerTaxId: '00113918205', customerName: null } })
    expect(createPayable({ ...base, Cliente: '', Proveedor: 'Edesur' })).toMatchObject({ request: { type: 'PURCHASE', supplierName: 'Edesur' } })
  })

  it('explains each problem in its column', () => {
    expect(createReceivable({ Cliente: '', Factura: '', Fecha: '', Vencimiento: 'pronto', Saldo: '' })).toEqual({
      errors: { customerName: CUSTOMER_REQUIRED, number: 'Es obligatorio', issueDate: 'Es obligatorio', dueDate: INVALID_DATE, balance: 'Es obligatorio' },
    })
    expect(createReceivable({ ...base, Fecha: '01/01/2090' })).toEqual({ errors: { issueDate: DATE_IN_FUTURE } })
    expect(createReceivable({ ...base, Vencimiento: '04/03/2024', ITBIS: '100.01' })).toEqual({ errors: { dueDate: DUE_BEFORE_DATE, itbis: ITBIS_OVER_BALANCE } })
    expect(createReceivable({ ...base, Saldo: '0' })).toEqual({ errors: { balance: POSITIVE } })
    expect(createReceivable({ ...base, Saldo: '-5' })).toEqual({ errors: { balance: NOT_AN_AMOUNT } })
    expect(createReceivable({ ...base, Saldo: '1.250,50' })).toEqual({ errors: { balance: AMBIGUOUS_AMOUNT } })
  })
})

describe('products', () => {
  it("the template's example is a valid item", () => {
    expect(createProduct(Object.fromEntries(PRODUCT_COLUMNS.map((importColumn) => [importColumn.header, importColumn.example])))).toMatchObject({
      request: { sku: 'TIN-001', categoryId: 'printing', brandId: 'hp', unit: 'BOX', price: '1250.00', initialStock: '24', minStock: '5', maxStock: '100' },
    })
  })

  it('only tracks inventory if the file includes stock', () => {
    expect(createProduct({ Nombre: 'Tinta', Precio: '1250.5' })).toEqual({ request: {
      type: 'PRODUCT', name: 'Tinta', unit: 'UNIT', categoryId: 'other', cost: '0.00', price: '1250.50', taxRate: '18.00', trackInventory: false,
      status: 'ACTIVE', availableForSale: true, availableForPurchase: true,
    } })
    expect(createProduct({ Nombre: 'Tinta', Precio: '1', Stock: '0' })).toMatchObject({ request: { trackInventory: true, initialStock: '0', minStock: '0' } })
  })

  it('understands ITBIS written as a percentage, number or text', () => {
    const rateOf = (ITBIS: string) => createProduct({ Nombre: 'A', Precio: '1', ITBIS })
    for (const text of ['18%', '18', '0.18', '']) expect(rateOf(text)).toMatchObject({ request: { taxRate: '18.00' } })
    expect(rateOf('0.16')).toMatchObject({ request: { taxRate: '16.00' } })
    expect(rateOf('exento')).toMatchObject({ request: { taxRate: '0.00', taxExempt: true } })
    expect(rateOf('0')).not.toHaveProperty('request.taxExempt')
  })

  it('neither guesses amounts with a decimal comma nor discards what does not apply to a service', () => {
    expect(createProduct({ Nombre: 'A', Precio: '1.250,50', Costo: '850,5' })).toMatchObject({ errors: { price: AMBIGUOUS_AMOUNT, cost: AMBIGUOUS_AMOUNT } })
    expect(createProduct({ Nombre: 'A', Precio: '1,250.50' })).toMatchObject({ request: { price: '1250.50' } })
    expect(createProduct({ Nombre: 'A', Precio: '1', Tipo: 'Servicio', Stock: '3' })).toEqual({ errors: { initialStock: ONLY_PRODUCT } })
    expect(createProduct({ Nombre: 'A', Precio: '1', Stock: '-3' })).toHaveProperty('errors.initialStock')
  })
})

it('sends in batches of 100, items with a code first', async () => {
  const createRow = (number: number, sku?: string) => ({ number, status: 'new', request: { name: `A${number}`, sku } }) as unknown as CheckedRow<never, never>
  const rows = [createRow(1), ...Array.from({ length: 120 }, (_, index) => createRow(index + 2, `S${index}`))]
  const send = vi.fn(async (batch: unknown[], validateOnly: boolean) => ({ newCount: validateOnly ? 0 : batch.length, existingRows: [] }))
  const progress = vi.fn()
  await importRows(rows, productImport(2, CATALOG) as never, send, progress)
  expect(send.mock.calls.map(([batch, validateOnly]) => [batch.length, validateOnly])).toEqual([[100, false], [21, false]])
  expect((send.mock.calls[1][0] as { name: string }[]).at(-1)?.name).toBe('A1')
  expect(progress.mock.calls).toEqual([[100], [121]])
})
