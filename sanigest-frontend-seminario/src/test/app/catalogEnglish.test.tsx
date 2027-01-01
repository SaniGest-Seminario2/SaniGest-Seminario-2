// @vitest-environment jsdom
import { cleanup, render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterAll, afterEach, beforeAll, expect, it, vi } from 'vitest'
import { routes } from '@/test/routes'
import { makeStore } from '@/store/store'
import { tokenReceived } from '@/store/slices/authSlice'
import { companySelected } from '@/store/slices/activeCompanySlice'
import { initialCompanySettings } from '@/test/companySettingsBackend'
import { CUSTOMER_COLUMNS, customerImport } from '@/services/customers/customerImport'
import { normalizeForMatching, readContent, templateSheets, type ImportColumn } from '@/services/data-import/importColumns'
import { FILE_LABEL } from '@/constants/dataImport'
import type { ProductCatalog } from '@/services/products/categories'
import { PRODUCT_COLUMNS, productImport } from '@/services/products/productImport'
import { SUPPLIER_COLUMNS, supplierImport } from '@/services/suppliers/supplierImport'
import { createCustomersHandlers, mockCustomers } from '@/mocks/customers'
import { createProductsHandlers } from '@/mocks/products'
import { createReceivablesHandlers } from '@/mocks/receivables'
import { createSalesHandlers } from '@/mocks/sales'
import { createSuppliersHandlers, mockSuppliers } from '@/mocks/suppliers'
import { writeXlsx, XLSX_TYPE } from '@/shared/lib/xlsx/writeXlsx'
import { leftInSpanish } from '@/test/english'
import { apiUrl, ok, permissionsHandler, server } from '@/test/server'

/** Customers, suppliers and products in English; an Excel file in Spanish can still be imported. */

// The language is set when the modules load: it is chosen before the `import`s.
vi.hoisted(() => {
  for (const flag of ['ENGLISH', 'CUSTOMERS', 'SUPPLIERS', 'PRODUCTS', 'SALES', 'INVOICES', 'RECEIVABLES']) vi.stubEnv(`VITE_FEATURE_${flag}`, 'true')
  localStorage.setItem('sanigest.language', 'en-US')
})

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
afterEach(() => { cleanup(); server.resetHandlers() })
afterAll(() => { server.close(); vi.unstubAllEnvs(); localStorage.clear() })

function openScreen(path: string) {
  server.use(
    permissionsHandler({ 1: [
      'CUSTOMERS_READ', 'CUSTOMERS_CREATE', 'CUSTOMERS_UPDATE', 'SUPPLIERS_READ', 'SUPPLIERS_CREATE', 'SUPPLIERS_UPDATE',
      'PRODUCTS_READ', 'PRODUCTS_CREATE', 'PRODUCTS_UPDATE', 'PRODUCTS_COST_READ', 'INVENTORY_READ', 'INVENTORY_MANAGE',
      'SALES_READ', 'RECEIVABLES_READ', 'PAYMENTS_READ', 'COMPANY_READ',
    ] }),
    http.get(apiUrl('/users/me'), () => ok({ id: 'u1', firstName: 'Ana', lastName: 'Pérez', email: 'ana@example.com' })),
    http.get(apiUrl('/users/me/companies'), () => ok([])),
    http.get(apiUrl('/companies/1'), () => ok({ id: 1, name: 'Ferretería Central', taxId: '131000009' })),
    http.get(apiUrl('/companies/1/settings'), () => ok(initialCompanySettings(1))),
    ...createCustomersHandlers({ latencyMs: 0 }),
    ...createSuppliersHandlers({ latencyMs: 0 }),
    ...createProductsHandlers({ latencyMs: 0 }),
    ...createSalesHandlers({ latencyMs: 0 }),
    ...createReceivablesHandlers({ latencyMs: 0 }),
  )
  const store = makeStore()
  store.dispatch(tokenReceived('t'))
  store.dispatch(companySelected(1))
  render(<Provider store={store}><RouterProvider router={createMemoryRouter(routes[0].children ?? [], { initialEntries: [path] })} /></Provider>)
}
const mainRegion = () => within(screen.getByRole('main'))

const customer = `/customers/${mockCustomers(1)[0].id}`
const supplier = `/suppliers/${mockSuppliers(1)[0].id}`

it.each([
  ['/customers', 'Customers', 'Import from Excel'],
  ['/customers/new', 'Customers', 'Billing address'],
  [customer, 'Customers', 'Usual tax receipt'],
  [`${customer}?tab=invoices`, 'Customers', 'Terms'],
  [`${customer}?tab=payments`, 'Customers', /^Payments for their credit invoices/],
  [`${customer}?tab=statement`, 'Customers', 'Collected'],
  [`${customer}/edit`, 'Customers', 'Edit customer'],
  ['/customers/import', 'Import customers', 'Prepare your file'],
  ['/suppliers', 'Suppliers', 'Import from Excel'],
  ['/suppliers/new', 'Suppliers', 'New supplier'],
  [supplier, 'Suppliers', 'Business terms'],
  [`${supplier}/edit`, 'Suppliers', 'Edit supplier'],
  ['/suppliers/import', 'Import suppliers', 'Prepare your file'],
  ['/products', 'Products and services', 'Low or out of stock'],
  ['/products/new', 'Products and services', 'Inventory control'],
  ['/products/count', 'Stock count', 'Counted'],
  ['/inventory', 'Stock', 'Left to sell'],
  ['/inventory/serials', 'Serial numbers', /^There are no serial numbers yet/],
  ['/inventory/transfers', 'Transfers', /^To move goods/],
  ['/inventory/warehouses', 'Warehouses', 'Main warehouse'],
  ['/products/import', 'Import products and services', 'Prepare your file'],
])('%s is in English', async (path, title, text) => {
  openScreen(path)
  expect(await screen.findByRole('heading', { level: 1, name: title })).toBeTruthy()
  await mainRegion().findAllByText(text)
  expect(leftInSpanish()).toEqual([])
})

it("a product's detail page, adjustment and edit form are in English", async () => {
  openScreen('/products/00000000-0000-4000-a000-000100000003')
  await mainRegion().findByText('Gross margin')
  expect(leftInSpanish()).toEqual([])
  await userEvent.click(mainRegion().getByRole('button', { name: 'Inventory' }))
  await userEvent.click(await mainRegion().findByRole('button', { name: 'Adjust stock' }))
  const dialog = within(screen.getByRole('dialog', { name: 'Adjust stock' }))
  expect(dialog.getByText(/^SaniGest shows/).textContent).toMatch(/^SaniGest shows [\d.,]+ of Papel bond A4\. Enter/)
  expect(dialog.getByRole('option', { name: 'Damaged' })).toBeTruthy()
  await userEvent.click(dialog.getByRole('button', { name: 'Cancel' }))
  await userEvent.click(mainRegion().getByRole('button', { name: 'Movements' }))
  await mainRegion().findByText(/^Stock goes up/)
  expect(leftInSpanish()).toEqual([])
  await userEvent.click(mainRegion().getByRole('button', { name: 'Kardex' }))
  await mainRegion().findByRole('cell', { name: 'Opening stock' })
  await userEvent.click(mainRegion().getByRole('button', { name: 'Correct value' }))
  await userEvent.click(within(screen.getByRole('dialog', { name: 'Correct value' })).getByRole('button', { name: 'Save correction' }))
  await screen.findByText('Enter the cost of each unit')
  expect(leftInSpanish()).toEqual([])
  await userEvent.click(mainRegion().getByRole('link', { name: 'Edit' }))
  await mainRegion().findByRole('heading', { name: 'Edit item' })
  expect(leftInSpanish()).toEqual([])
})

it('the country is shown in English and saved in Spanish', async () => {
  openScreen('/customers/new')
  const country = await mainRegion().findByLabelText(/^Country/) as HTMLSelectElement
  expect(country.selectedOptions[0].text).toBe('Dominican Republic')
  expect(country.value).toBe('DO')
  expect(mainRegion().getByLabelText(/^Province/).tagName).toBe('SELECT')
})

const readImportRow = <F extends string>(columns: readonly ImportColumn<F>[], cells: Record<string, string>) => {
  const { rows: [row], ignored } = readContent([Object.keys(cells), Object.values(cells)].map((current, index) => ({ number: index + 1, cells: current })), columns)
  expect({ ignored, errors: row.errors }).toEqual({ ignored: [], errors: {} })
  return row.values
}

const CATALOG: ProductCatalog = {
  categories: [{ id: 't', companyId: 1, systemCode: 'TECHNOLOGY', name: null, parentId: null, kind: 'PRODUCT', active: true, version: 0 }], brands: [],
}

it('a file in Spanish or in English yields the same data', () => {
  const customers = ([
    { 'Nombre o razón social': 'Ana SRL', 'Tipo de cliente': 'Persona jurídica', RNC: '401-00755-1', Teléfono: '809-555-1234', País: 'República Dominicana', 'Comprobante habitual': 'Crédito fiscal', 'Condición de pago': 'Ambas', Categoría: 'Mayorista', Estado: 'Inactivo' },
    { 'Name or company name': 'Ana SRL', 'Customer type': 'Company', 'Tax ID': '401-00755-1', Phone: '809-555-1234', Country: 'Dominican Republic', 'Usual tax receipt': 'Tax credit', 'Payment terms': 'Both', Category: 'Wholesale', Status: 'Inactive' },
  ] as Record<string, string>[]).map((cells) => customerImport.parse(readImportRow(CUSTOMER_COLUMNS, cells)))
  expect(customers[0]).toMatchObject({ request: { customerType: 'LEGAL_ENTITY', fiscalReceiptType: 'TAX_CREDIT', paymentTerm: 'BOTH', category: 'WHOLESALE', status: 'INACTIVE', country: 'DO' } })
  expect(customers[1]).toEqual(customers[0])

  const suppliers = ([
    { Suplidor: 'Cibao SRL', 'RNC o cédula': '401-00755-1', Teléfono: '809-555-1234', 'Tipo de suministro': 'Bienes', Categoría: 'Mantenimiento', Condición: 'A crédito', 'Plazo de crédito': '30 días' },
    { Vendor: 'Cibao SRL', 'RNC or cédula': '401-00755-1', Phone: '809-555-1234', 'Supply type': 'Goods', Category: 'Maintenance', Terms: 'On credit', 'Credit term': '30 days' },
  ] as Record<string, string>[]).map((cells) => supplierImport.parse(readImportRow(SUPPLIER_COLUMNS, cells)))
  expect(suppliers[0]).toMatchObject({ request: { supplyType: 'PRODUCTS', category: 'MAINTENANCE', paymentTerm: 'CREDIT', creditTermDays: 30 } })
  expect(suppliers[1]).toEqual(suppliers[0])

  const products = ([
    { Artículo: 'Tinta', 'Código (SKU)': 'T-1', Tipo: 'Producto', Categoría: 'Tecnología', 'Precio sin ITBIS': '10', ITBIS: 'Exento', Unidad: 'Cajas', Existencias: '4', 'Stock mínimo': '1' },
    { Item: 'Tinta', 'Code (SKU)': 'T-1', Type: 'Product', Category: 'Technology', 'Price without ITBIS': '10', Tax: 'Exempt', Unit: 'Boxes', 'Opening stock': '4', 'Minimum stock': '1' },
  ] as Record<string, string>[]).map((cells) => productImport(2, CATALOG).parse(readImportRow(PRODUCT_COLUMNS, cells)))
  expect(products[0]).toMatchObject({ request: { type: 'PRODUCT', categoryId: 't', taxExempt: true, unit: 'BOX', initialStock: '4', minStock: '1' } })
  expect(products[1]).toEqual(products[0])
})

it.each([
  ['customers', CUSTOMER_COLUMNS], ['suppliers', SUPPLIER_COLUMNS], ['products', PRODUCT_COLUMNS],
] as const)('the %s template is in English, can be read back, and no name stands for two things', (_name, columns) => {
  const all = columns as readonly ImportColumn[]
  const [sheet, help] = templateSheets('Sheet', all)
  expect([help.name, ...help.columns.map((column) => column.header)]).toEqual(['Instructions', 'Column', 'Required', 'What to enter', 'Example'])
  readImportRow(all, Object.fromEntries(sheet.columns.map((column, index) => [column.header, help.rows?.[index][3] ?? ''])))
  for (const { options } of sheet.columns) {
    expect(options?.join(',').length ?? 0).toBeLessThanOrEqual(255)
    expect(options?.some((option) => option.includes(',')) ?? false).toBe(false)
  }
  const findRepeated = (groups: string[][]) => {
    const names = groups.flatMap((group) => [...new Set(group.map(normalizeForMatching))])
    return names.filter((name, index) => names.indexOf(name) !== index)
  }
  expect(findRepeated(all.map((importColumn) => [importColumn.header, ...importColumn.aliases ?? []]))).toEqual([])
  for (const { options = [] } of all) expect(findRepeated(options.map((option) => [option.value, option.label, ...option.aliases ?? []]))).toEqual([])
})

it('imports a Spanish file with the screen in English', async () => {
  openScreen('/customers/import')
  server.use(http.post(apiUrl('/companies/1/customers/import'), () => ok({ newCount: 1, existingRows: [] })))
  const file = new File([writeXlsx([{
    name: 'Datos', columns: ['Nombre', 'Condición de pago', 'Zona'].map((header) => ({ header, width: 10 })), rows: [['Ana Gómez', 'Contado', 'N'], ['Luis Díaz', 'Fiado', 'N']],
  }])], 'datos.xlsx', { type: XLSX_TYPE })
  await screen.findByRole('heading', { name: 'Import customers' })
  await userEvent.upload(screen.getByLabelText(FILE_LABEL), file)
  await screen.findByRole('table', { name: 'File contents' })
  expect(mainRegion().getByText(/is not valid/).textContent).toBe('Payment terms: “Fiado” is not valid. Use: Cash, Credit, Both')
  expect(leftInSpanish()).toEqual([])
  await userEvent.click(screen.getByRole('button', { name: 'Import 1 customer' }))
  expect(await screen.findByText('1 customer added.')).toBeTruthy()
})
