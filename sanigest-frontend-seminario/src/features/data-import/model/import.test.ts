import { describe, expect, it, vi } from 'vitest'
import { customerImport, CUSTOMER_COLUMNS } from '@/features/customers/model/importSpec'
import { ONLY_PRODUCT, productImport, PRODUCT_COLUMNS } from '@/features/products/model/importSpec'
import { PAYABLE_COLUMNS, payableImport } from '@/features/payables/model/importSpec'
import { CUSTOMER_REQUIRED, RECEIVABLE_COLUMNS, receivableImport } from '@/features/receivables/model/importSpec'
import { DATE_IN_FUTURE, DUE_BEFORE_DATE, ITBIS_OVER_BALANCE, NOT_AN_AMOUNT, POSITIVE } from '@/features/shared-ledger/model/openingBalance'
import { ONLY_CREDIT, SUPPLIER_COLUMNS, supplierImport } from '@/features/suppliers/model/importSpec'
import { AMBIGUOUS_AMOUNT, dateOf, INVALID_DATE } from './values'
import { importRows, type CheckedRow } from './importer'
import { EMPTY_FILE, fold, missingColumns, readContent, templateSheets } from './columns'

const sheet = (...rows: string[][]) => rows.map((cells, i) => ({ number: i + 1, cells }))
const customer = (cells: Record<string, string>) => {
  const { rows: [{ values }] } = readContent(sheet(Object.keys(cells), Object.values(cells)), CUSTOMER_COLUMNS)
  return customerImport.parse(values)
}
const product = (cells: Record<string, string>) => {
  const { rows: [{ values }] } = readContent(sheet(Object.keys(cells), Object.values(cells)), PRODUCT_COLUMNS)
  return productImport(2).parse(values)
}

describe('columns', () => {
  it('recognizes the headers without accents, uppercase or clarifications, below a title', () => {
    expect(fold('  Código (SKU) * ')).toBe('codigo')
    const content = readContent(sheet(['Listado 2026'], ['CEDULA/RNC', 'Zona', 'nombre'], ['1', 'Norte', 'Ana']), CUSTOMER_COLUMNS)
    expect(content.ignored).toEqual(['Zona'])
    expect(content.rows).toHaveLength(1)
    expect(content.rows[0]).toMatchObject({ number: 3, values: { fullName: 'Ana', taxId: '1', email: '' } })
  })

  it('explains what is missing', () => {
    expect(() => readContent(sheet(['Nombre'], ['Tinta']), PRODUCT_COLUMNS)).toThrow(missingColumns(['Precio sin ITBIS']))
    expect(() => readContent([], CUSTOMER_COLUMNS)).toThrow(missingColumns(['Nombre o razón social']))
    expect(() => readContent(sheet(['Nombre']), CUSTOMER_COLUMNS)).toThrow(EMPTY_FILE)
  })

  it('warns about a value that is not in the list', () => {
    const { rows: [row] } = readContent(sheet(['Nombre', 'Condición de pago'], ['Ana', 'Fiado']), CUSTOMER_COLUMNS)
    expect(row.errors).toEqual({ paymentTerm: '«Fiado» no es válido. Usa: Contado, Crédito, Ambas' })
  })

  it.each([
    ['customers', CUSTOMER_COLUMNS], ['suppliers', SUPPLIER_COLUMNS], ['products', PRODUCT_COLUMNS], ['receivable balances', RECEIVABLE_COLUMNS], ['payable balances', PAYABLE_COLUMNS],
  ] as const)('the %s template can be read back and fits in the Excel lists', (_name, columns) => {
    const [first, help] = templateSheets('Hoja', columns)
    const headers = first.columns.map((c) => c.header)
    const example = help.rows?.map((row) => row[3]) ?? []
    const content = readContent(sheet(headers, example), columns as unknown as typeof CUSTOMER_COLUMNS)
    expect(content.ignored).toEqual([])
    expect(content.rows[0].errors).toEqual({})
    for (const { options } of first.columns) {
      expect(options?.join(',').length ?? 0).toBeLessThanOrEqual(255)
      expect(options?.some((o) => o.includes(',')) ?? false).toBe(false)
    }
  })
})

describe('customers', () => {
  it("the template's example is a valid customer", () => {
    expect(customer(Object.fromEntries(CUSTOMER_COLUMNS.map((c) => [c.header, c.example])))).toMatchObject({
      request: { customerType: 'LEGAL_ENTITY', taxId: '401007551', fiscalReceiptType: 'TAX_CREDIT', paymentTerm: 'CREDIT', category: 'WHOLESALE' },
    })
  })

  it('infers the type and restores the zeros Excel strips from the cédula', () => {
    expect(customer({ Nombre: 'Ana', Cédula: '113918205' })).toMatchObject({ request: { customerType: 'INDIVIDUAL', taxId: '00113918205' } })
    expect(customer({ Nombre: 'X SRL', RNC: '401007551' })).toMatchObject({ request: { customerType: 'LEGAL_ENTITY', taxId: '401007551' } })
    expect(customer({ Nombre: 'Ana' })).toMatchObject({ request: { customerType: 'INDIVIDUAL', country: 'DO', status: 'ACTIVE' } })
    expect(customer({ Nombre: 'Ana', País: 'haiti' })).toMatchObject({ request: { country: 'HT' } })
    expect(customer({ Nombre: 'Ana', País: 'Rep. Dom.' })).toMatchObject({ errors: { country: 'País no reconocido' } })
  })

  it('applies the creation rules', () => {
    expect(customer({ Nombre: 'Ana', 'Condición de pago': 'Crédito', Comprobante: 'B01', RNC: '' }))
      .toEqual({ errors: { primaryPhone: expect.any(String), taxId: expect.any(String) } })
    expect(customer({ Nombre: '', RNC: '123' })).toEqual({ errors: { fullName: 'Es obligatorio', taxId: expect.any(String) } })
  })
})

describe('suppliers', () => {
  const supplier = (cells: Record<string, string>) => {
    const { rows: [{ values, errors }] } = readContent(sheet(Object.keys(cells), Object.values(cells)), SUPPLIER_COLUMNS)
    expect(errors).toEqual({})
    return supplierImport.parse(values)
  }

  it("the template's example is a valid supplier", () => {
    expect(supplier(Object.fromEntries(SUPPLIER_COLUMNS.map((c) => [c.header, c.example])))).toMatchObject({
      request: { taxId: '401007551', supplyType: 'PRODUCTS', category: 'MATERIALS_AND_SUPPLIES', paymentTerm: 'CREDIT', creditTermDays: 30 },
    })
  })

  it('the name and the document are enough, with the zeros Excel strips from the cédula', () => {
    expect(supplier({ Suplidor: 'Ana', Cédula: '113918205' })).toEqual({
      request: { name: 'Ana', taxId: '00113918205', supplyType: 'BOTH', category: 'OTHER', paymentTerm: 'CASH', status: 'ACTIVE' },
    })
  })

  it('applies the creation rules', () => {
    expect(supplier({ Nombre: 'Ana', RNC: '' })).toEqual({ errors: { taxId: 'Es obligatorio' } })
    expect(supplier({ Nombre: 'Ana', RNC: '401007551', Condición: 'Crédito', Plazo: '' }))
      .toEqual({ errors: { creditTermDays: expect.any(String), phone: expect.any(String) } })
    expect(supplier({ Nombre: 'Ana', RNC: '401007551', Plazo: '30' })).toEqual({ errors: { creditTermDays: ONLY_CREDIT } })
  })
})

describe('opening balances', () => {
  const receivable = (cells: Record<string, string>) => {
    const { rows: [{ values }] } = readContent(sheet(Object.keys(cells), Object.values(cells)), RECEIVABLE_COLUMNS)
    return receivableImport.parse(values)
  }
  const payable = (cells: Record<string, string>) => {
    const { rows: [{ values }] } = readContent(sheet(Object.keys(cells), Object.values(cells)), PAYABLE_COLUMNS)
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
    expect(receivable(Object.fromEntries(RECEIVABLE_COLUMNS.map((c) => [c.header, c.example])))).toEqual({
      request: {
        customerTaxId: '401007551', customerName: 'Distribuidora La Económica SRL', number: '2026-0415', issueDate: '2026-11-15',
        dueDate: '2026-12-15', balance: '11800.00', itbis: '1800.00',
      },
    })
    expect(payable(Object.fromEntries(PAYABLE_COLUMNS.map((c) => [c.header, c.example])))).toMatchObject({
      request: { supplierTaxId: '401007551', type: 'EXPENSE', documentDate: '2026-11-15' },
    })
    vi.useRealTimers()
  })

  it('the name or the document is enough; optional values go as null', () => {
    expect(receivable(base)).toEqual({
      request: { customerTaxId: null, customerName: 'Ana', number: 'A-1', issueDate: '2024-03-05', dueDate: null, balance: '100.00', itbis: null },
    })
    expect(receivable({ ...base, Cliente: '', RNC: '113918205' })).toMatchObject({ request: { customerTaxId: '00113918205', customerName: null } })
    expect(payable({ ...base, Cliente: '', Proveedor: 'Edesur' })).toMatchObject({ request: { type: 'PURCHASE', supplierName: 'Edesur' } })
  })

  it('explains each problem in its column', () => {
    expect(receivable({ Cliente: '', Factura: '', Fecha: '', Vencimiento: 'pronto', Saldo: '' })).toEqual({
      errors: { customerName: CUSTOMER_REQUIRED, number: 'Es obligatorio', issueDate: 'Es obligatorio', dueDate: INVALID_DATE, balance: 'Es obligatorio' },
    })
    expect(receivable({ ...base, Fecha: '01/01/2090' })).toEqual({ errors: { issueDate: DATE_IN_FUTURE } })
    expect(receivable({ ...base, Vencimiento: '04/03/2024', ITBIS: '100.01' })).toEqual({ errors: { dueDate: DUE_BEFORE_DATE, itbis: ITBIS_OVER_BALANCE } })
    expect(receivable({ ...base, Saldo: '0' })).toEqual({ errors: { balance: POSITIVE } })
    expect(receivable({ ...base, Saldo: '-5' })).toEqual({ errors: { balance: NOT_AN_AMOUNT } })
    expect(receivable({ ...base, Saldo: '1.250,50' })).toEqual({ errors: { balance: AMBIGUOUS_AMOUNT } })
  })
})

describe('products', () => {
  it("the template's example is a valid item", () => {
    expect(product(Object.fromEntries(PRODUCT_COLUMNS.map((c) => [c.header, c.example])))).toMatchObject({
      request: { sku: 'TIN-001', category: 'TECHNOLOGY', unit: 'BOX', price: '1250.00', initialStock: '24', minStock: '5', maxStock: '100' },
    })
  })

  it('only tracks inventory if the file includes stock', () => {
    expect(product({ Nombre: 'Tinta', Precio: '1250.5' })).toEqual({ request: {
      type: 'PRODUCT', name: 'Tinta', unit: 'UNIT', category: 'OTHER', cost: '0.00', price: '1250.50', taxRate: '18.00', trackInventory: false,
      status: 'ACTIVE', availableForSale: true, availableForPurchase: true,
    } })
    expect(product({ Nombre: 'Tinta', Precio: '1', Stock: '0' })).toMatchObject({ request: { trackInventory: true, initialStock: '0', minStock: '0' } })
  })

  it('understands ITBIS written as a percentage, number or text', () => {
    const rate = (ITBIS: string) => product({ Nombre: 'A', Precio: '1', ITBIS })
    for (const text of ['18%', '18', '0.18', '']) expect(rate(text)).toMatchObject({ request: { taxRate: '18.00' } })
    expect(rate('0.16')).toMatchObject({ request: { taxRate: '16.00' } })
    expect(rate('exento')).toMatchObject({ request: { taxRate: '0.00', taxExempt: true } })
    expect(rate('0')).not.toHaveProperty('request.taxExempt')
  })

  it('neither guesses amounts with a decimal comma nor discards what does not apply to a service', () => {
    expect(product({ Nombre: 'A', Precio: '1.250,50', Costo: '850,5' })).toMatchObject({ errors: { price: AMBIGUOUS_AMOUNT, cost: AMBIGUOUS_AMOUNT } })
    expect(product({ Nombre: 'A', Precio: '1,250.50' })).toMatchObject({ request: { price: '1250.50' } })
    expect(product({ Nombre: 'A', Precio: '1', Tipo: 'Servicio', Stock: '3' })).toEqual({ errors: { initialStock: ONLY_PRODUCT } })
    expect(product({ Nombre: 'A', Precio: '1', Stock: '-3' })).toHaveProperty('errors.initialStock')
  })
})

it('sends in batches of 100, items with a code first', async () => {
  const row = (number: number, sku?: string) => ({ number, status: 'new', request: { name: `A${number}`, sku } }) as unknown as CheckedRow<never, never>
  const rows = [row(1), ...Array.from({ length: 120 }, (_, i) => row(i + 2, `S${i}`))]
  const send = vi.fn(async (batch: unknown[], validateOnly: boolean) => ({ newCount: validateOnly ? 0 : batch.length, existingRows: [] }))
  const progress = vi.fn()
  await importRows(rows, productImport(2) as never, send, progress)
  expect(send.mock.calls.map(([batch, validateOnly]) => [batch.length, validateOnly])).toEqual([[100, false], [21, false]])
  expect((send.mock.calls[1][0] as { name: string }[]).at(-1)?.name).toBe('A1')
  expect(progress.mock.calls).toEqual([[100], [121]])
})
