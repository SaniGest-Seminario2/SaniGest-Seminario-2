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
import { normalizeForMatching, readContent, templateSheets, type ImportColumn } from '@/services/data-import/importColumns'
import { PAYABLE_COLUMNS, payableImport } from '@/services/payables/payableImport'
import type { ReceivedInvoice } from '@/types/receivedInvoices'
import { RECEIVABLE_COLUMNS, receivableImport } from '@/services/receivables/receivableImport'
import { agingCsv } from '@/services/shared-ledger/agingReport'
import { overdueText } from '@/constants/sharedLedger'
import { createCustomersHandlers } from '@/mocks/customers'
import { createMovementsHandlers } from '@/mocks/movements'
import { createPayablesHandlers, payableIdOf } from '@/mocks/payables'
import { createProductsHandlers } from '@/mocks/products'
import { createPurchasesHandlers } from '@/mocks/purchases'
import { createReceivablesHandlers } from '@/mocks/receivables'
import { createSuppliersHandlers } from '@/mocks/suppliers'
import { withholdingRatesHandler } from '@/mocks/withholding'
import { english, leftInSpanish } from '@/test/english'
import { apiUrl, ok, permissionsHandler, server } from '@/test/server'

/** Purchases, received invoices, accounts receivable and payable in English; the printed purchase comes out in Spanish. */

// The language is set when the modules load: it is chosen before the `import`s.
vi.hoisted(() => {
  for (const flag of ['ENGLISH', 'PURCHASES', 'SUPPLIERS', 'PRODUCTS', 'CUSTOMERS', 'INVOICES', 'RECEIVABLES', 'PAYABLES']) {
    vi.stubEnv(`VITE_FEATURE_${flag}`, 'true')
  }
  localStorage.setItem('sanigest.language', 'en-US')
})

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
afterEach(() => { cleanup(); server.resetHandlers(); vi.restoreAllMocks() })
afterAll(() => { server.close(); vi.unstubAllEnvs(); localStorage.clear() })

const RECEIVED: ReceivedInvoice = {
  id: 'r1', issuerTaxId: '131000002', issuerName: 'Papelera del Sol SRL', ncf: 'E310000000042', issueDate: '2026-12-20',
  paymentCondition: 'CREDIT', dueDate: '2027-01-19', subtotal: '1425.00', discount: '0.00', itbis: '256.50', total: '1681.50',
  taxes: { selectiveTax: '0.00', otherTaxes: '0.00', legalTip: '0.00' }, receivedAt: '2026-12-20T15:00:00Z', status: 'PENDING', reason: null,
  respondedBy: null, respondedAt: null, responseSent: false, supplierId: null, purchase: null,
  lines: [{ description: 'Resma de papel', quantity: '5', unitPrice: '285.00', discountPercent: '0.00', itbisRate: '18.00', total: '1681.50' }],
}

function openScreen(path: string) {
  server.use(
    permissionsHandler({ 1: [
      'PURCHASES_READ', 'DGII_MODULES', 'PURCHASES_CREATE', 'PURCHASES_UPDATE', 'EXPENSES_READ', 'EXPENSES_CREATE', 'EXPENSES_UPDATE',
      'SUPPLIERS_READ', 'SUPPLIERS_CREATE', 'PRODUCTS_READ', 'PRODUCTS_COST_READ', 'CUSTOMERS_READ', 'INVOICES_READ', 'COMPANY_READ',
      'RECEIVABLES_READ', 'RECEIVABLES_MANAGE', 'PAYMENTS_READ', 'PAYMENTS_CREATE', 'PAYABLES_READ', 'PAYABLES_MANAGE', 'REPORTS_EXPORT',
    ] }),
    http.get(apiUrl('/users/me'), () => ok({ id: 'u1', firstName: 'Ana', lastName: 'Pérez', email: 'ana@example.com' })),
    http.get(apiUrl('/users/me/companies'), () => ok([])),
    http.get(apiUrl('/companies/1'), () => ok({ id: 1, name: 'Ferretería Central', taxId: '131000009' })),
    http.get(apiUrl('/companies/1/settings'), () => ok(initialCompanySettings(1))),
    http.get(apiUrl('/companies/1/received-invoices'), () => ok({
      items: [{ ...RECEIVED, lines: [] }], page: 0, size: 20, totalElements: 1, totalPages: 1, available: true, simulated: true,
    })),
    http.get(apiUrl('/companies/1/received-invoices/r1'), () => ok(RECEIVED)),
    withholdingRatesHandler(),
    ...createPurchasesHandlers({ latencyMs: 0 }), ...createSuppliersHandlers({ latencyMs: 0 }),
    ...createProductsHandlers({ latencyMs: 0 }), ...createMovementsHandlers({ latencyMs: 0 }),
    ...createCustomersHandlers({ latencyMs: 0 }),
    ...createReceivablesHandlers({ latencyMs: 0 }), ...createPayablesHandlers({ latencyMs: 0 }),
  )
  const store = makeStore()
  store.dispatch(tokenReceived('t'))
  store.dispatch(companySelected(1))
  render(<Provider store={store}><RouterProvider router={createMemoryRouter(routes[0].children ?? [], { initialEntries: [path] })} /></Provider>)
}
const mainRegion = () => within(screen.getByRole('main'))
const clickButton = async (name: string) => userEvent.click(await mainRegion().findByRole('button', { name }))
const purchasePath = (index: number) => `/purchases/00000000-0000-4000-b000-0001${String(index).padStart(8, '0')}`
const receivablePath = (index: number) => `/receivables/00000000-0000-4000-d000-0001${String(index).padStart(8, '0')}`
const payablePath = (index: number) => `/payables/${payableIdOf(1, index)}`

it.each([
  ['/purchases', 'Purchases and expenses', 'Operating expenses'],
  ['/purchases/new', 'Purchases and expenses', 'Record purchase or expense'],
  [purchasePath(0), 'Purchases and expenses', '09 · Purchases and expenses in cost of sales'],
  [purchasePath(2), 'Purchases and expenses', 'Electricity'],
  [purchasePath(4), 'Purchases and expenses', 'IT equipment'],
  [`${purchasePath(1)}?tab=receptions`, 'Purchases and expenses', 'Deliveries received'],
  [`${purchasePath(0)}?tab=receptions`, 'Purchases and expenses', /^All goods were received/],
  [`${purchasePath(0)}?tab=payments`, 'Purchases and expenses', /^Cash transaction/],
  [`${purchasePath(0)}?tab=notes`, 'Purchases and expenses', /^The supplier has not sent/],
  [`${purchasePath(10)}/edit`, 'Purchases and expenses', 'Edit draft CMP-000011'],
  [`${purchasePath(11)}/edit`, 'Purchases and expenses', 'Expense details'],
  ['/purchases/received', 'Received invoices', 'To answer'],
  ['/purchases/received/r1', 'Received invoice', /is not one of your suppliers/],
  ['/receivables', 'Accounts receivable', 'Collected in the period'],
  ['/receivables/by-customer', 'Aging by customer', /^Balances as of/],
  ['/receivables/import', 'Import balances receivable', 'Prepare your file'],
  [receivablePath(4), 'Accounts receivable', 'Days overdue'],
  ['/payables', 'Accounts payable', 'Paid in the period'],
  ['/payables/by-supplier', 'Aging by supplier', /^Balances as of/],
  ['/payables/import', 'Import balances payable', 'Prepare your file'],
  [payablePath(4), 'Accounts payable', 'Payment no.'],
])('%s is in English', async (path, title, text) => {
  openScreen(path)
  expect(await screen.findByRole('heading', { level: 1, name: title })).toBeTruthy()
  await mainRegion().findAllByText(text)
  expect(leftInSpanish()).toEqual([])
})

it.each([
  [`${purchasePath(1)}?tab=receptions`, 'Record receipt of goods', /^Enter how much of each product arrived/],
  [`${purchasePath(0)}?tab=notes`, 'Record supplier note', /^Enter the amounts exactly/],
  ['/purchases/received', 'Receive test invoice', /^Test environment/],
  ['/purchases/received/r1', 'Reject', /^Papelera del Sol SRL and the DGII are notified/],
  ['/purchases/received/r1', 'Approve', /^Papelera del Sol SRL and the DGII are notified/],
  ['/receivables', 'Automatic reminders', /^Choose when to send payment reminders/],
  [receivablePath(4), 'Send reminder', /will receive an email with account FAC-900005/],
  [receivablePath(4), 'Record payment', /^Between the issue date/],
  [payablePath(4), 'Record payment', /^Between the document date/],
])('in %s, the "%s" dialog is in English', async (path, button, text) => {
  openScreen(path)
  await clickButton(button)
  await within(await screen.findByRole('dialog')).findByText(text)
  expect(leftInSpanish()).toEqual([])
})

it('the withholdings of a collection and of a payment are in English', async () => {
  openScreen(payablePath(1))
  await clickButton('Record payment')
  await userEvent.click(await screen.findByRole('checkbox', { name: /^Withhold taxes from the supplier/ }))
  const preview = await screen.findByText((_text, element) => element?.tagName === 'P' && /The supplier receives:/.test(element.textContent))
  expect(preview.textContent).toMatch(/^ISR withheld: RD\$\s0\.00 · ITBIS withheld: RD\$\s0\.00The supplier receives: RD\$/)
  expect(leftInSpanish()).toEqual([])
  cleanup()
  openScreen(receivablePath(0))
  await clickButton('Record payment')
  await userEvent.click(await screen.findByRole('checkbox', { name: /^The customer withheld taxes/ }))
  expect(await screen.findByText(/^Money coming in:/)).toBeTruthy()
  expect(leftInSpanish()).toEqual([])
})

it('a purchase is shown in English and printed in Spanish', async () => {
  openScreen(purchasePath(4))
  await mainRegion().findByText('IT equipment')
  const labelTexts = () => [...screen.getByRole('main').querySelectorAll('dt, dd, th, small, [class*=badge]')].map((element) => element.textContent)
  vi.spyOn(window, 'print').mockImplementation(() => {
    window.dispatchEvent(new Event('beforeprint'))
    expect(labelTexts()).toEqual(expect.arrayContaining([
      'Tipo de operación', 'Activo', 'Equipos informáticos', 'Crédito', 'Costo unitario', 'Bienes sin ITBIS', 'Pagado', 'Parcial', '10 · Adquisiciones de activos',
    ]))
    expect(labelTexts().filter((label) => english.has(label ?? ''))).toEqual([])
    window.dispatchEvent(new Event('afterprint'))
  })
  await clickButton('Print')
  expect(window.print).toHaveBeenCalledOnce()
  expect(await mainRegion().findByText('IT equipment')).toBeTruthy()
  expect(leftInSpanish()).toEqual([])
})

it('the aging report is exported in English and the days match', () => {
  expect(agingCsv('Customer', []).match(/"[^"]+"/g)).toEqual(
    ['"Customer"', '"Not due yet"', '"1–30 days"', '"31–60 days"', '"61–90 days"', '"Over 90 days"', '"Overdue"', '"Balance due"'])
  expect([overdueText(1), overdueText(3)]).toEqual(['1 day overdue', '3 days overdue'])
})

const readImportRow = <F extends string>(columns: readonly ImportColumn<F>[], cells: Record<string, string>) => {
  const { rows: [row], ignored } = readContent([Object.keys(cells), Object.values(cells)].map((current, index) => ({ number: index + 1, cells: current })), columns)
  expect({ ignored, errors: row.errors }).toEqual({ ignored: [], errors: {} })
  return row.values
}

it('a balances file in Spanish or in English yields the same data', () => {
  const receivables = ([
    { Cliente: 'Ana SRL', RNC: '401-00755-1', 'No. factura': 'F-1', Emisión: '15/11/2026', Vence: '15/12/2026', 'Balance pendiente': '118', ITBIS: '18' },
    { Customer: 'Ana SRL', 'Tax ID': '401-00755-1', 'Invoice number': 'F-1', 'Invoice date': '15/11/2026', 'Due date': '15/12/2026', 'Balance due': '118', 'ITBIS included in the balance': '18' },
  ] as Record<string, string>[]).map((cells) => receivableImport.parse(readImportRow(RECEIVABLE_COLUMNS, cells)))
  expect(receivables[0]).toMatchObject({ request: { customerName: 'Ana SRL', number: 'F-1', issueDate: '2026-11-15', dueDate: '2026-12-15' } })
  expect(receivables[1]).toEqual(receivables[0])

  const payables = ([
    { Suplidor: 'Cibao SRL', Tipo: 'Servicios', Factura: 'F-1', Fecha: '15/11/2026', Saldo: '118' },
    { Vendor: 'Cibao SRL', Type: 'Expense', Invoice: 'F-1', Date: '15/11/2026', Balance: '118' },
  ] as Record<string, string>[]).map((cells) => payableImport.parse(readImportRow(PAYABLE_COLUMNS, cells)))
  expect(payables[0]).toMatchObject({ request: { supplierName: 'Cibao SRL', type: 'EXPENSE', documentDate: '2026-11-15' } })
  expect(payables[1]).toEqual(payables[0])
})

it.each([
  ['receivable', RECEIVABLE_COLUMNS], ['payable', PAYABLE_COLUMNS],
] as const)('the %s balances template can be read back and no name stands for two columns', (_name, columns) => {
  const all = columns as readonly ImportColumn[]
  const [sheet, help] = templateSheets('Sheet', all)
  readImportRow(all, Object.fromEntries(sheet.columns.map((column, index) => [column.header, help.rows?.[index][3] ?? ''])))
  const names = all.flatMap((importColumn) => [...new Set([importColumn.header, ...importColumn.aliases ?? []].map(normalizeForMatching))])
  expect(names.filter((name, index) => names.indexOf(name) !== index)).toEqual([])
})
