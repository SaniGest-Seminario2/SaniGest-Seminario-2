// @vitest-environment jsdom
import { cleanup, render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterAll, afterEach, beforeAll, beforeEach, expect, it, vi } from 'vitest'
import { routes } from '@/test/routes'
import { makeStore } from '@/store/store'
import { tokenReceived } from '@/store/slices/authSlice'
import { companySelected } from '@/store/slices/activeCompanySlice'
import { initialCompanySettings } from '@/test/companySettingsBackend'
import { normalizeForMatching, readContent, templateSheets } from '@/services/data-import/importColumns'
import { categoryLabel, conceptLabel } from '@/services/movements/labels'
import { MANUAL_CATEGORIES } from '@/types/movements'
import { STATEMENT_COLUMNS, statementImport } from '@/services/reconciliation/statementImport'
import { calculateIt1, entriesFormValues, entriesOf, PAID_COLUMNS } from '@/services/reports/it1'
import { monthLabel } from '@/services/reports/monthClosing'
import { createAnalyticsHandlers } from '@/mocks/analytics'
import { createCustomersHandlers } from '@/mocks/customers'
import { createIt1Handlers, mockPurchasesIt1, mockSalesIt1 } from '@/mocks/it1'
import { createMonthClosingHandlers } from '@/mocks/monthClosing'
import { accountIdOf, createMovementsHandlers, mockLedger, resetMovementsMock } from '@/mocks/movements'
import { createProductsHandlers } from '@/mocks/products'
import { createReceivablesHandlers } from '@/mocks/receivables'
import { createReconciliationHandlers, resetReconciliationMock } from '@/mocks/reconciliation'
import { createReport606Handlers } from '@/mocks/report606'
import { createReportsHandlers } from '@/mocks/reports'
import { createSalesTaxReportHandlers } from '@/mocks/salesTaxReports'
import { createTaxFilingHandlers } from '@/mocks/taxFilings'
import { leftInSpanish as allLeftInSpanish } from '@/test/english'
import { apiUrl, ok, permissionsHandler, server } from '@/test/server'

/** Income and expenses, reconciliation, dashboard and reports in English; what is saved and what is printed, in Spanish. */

// The language is set when the modules load: it is chosen before the `import`s.
vi.hoisted(() => {
  for (const flag of ['ENGLISH', 'MOVEMENTS', 'DASHBOARD', 'REPORTS', 'PRODUCTS', 'CUSTOMERS', 'INVOICES', 'RECEIVABLES', 'PURCHASES', 'PAYABLES']) {
    vi.stubEnv(`VITE_FEATURE_${flag}`, 'true')
  }
  localStorage.setItem('sanigest.language', 'en-US')
})

const NOW = new Date('2026-12-23T15:00:00Z')
const BANK = accountIdOf(1, 'BANRESERVAS')
const STATEMENT = `/movements/reconciliation?account=${BANK}`

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => {
  vi.useFakeTimers({ toFake: ['Date'] })
  vi.setSystemTime(NOW)
})
afterEach(() => {
  cleanup()
  server.resetHandlers()
  resetMovementsMock()
  resetReconciliationMock()
  vi.restoreAllMocks()
  vi.useRealTimers()
})
afterAll(() => { server.close(); vi.unstubAllEnvs(); localStorage.clear() })

function openScreen(path: string, without: string[] = []) {
  const bodies: unknown[] = []
  server.use(
    permissionsHandler({ 1: [
      'REPORTS_READ', 'DGII_MODULES', 'REPORTS_EXPORT', 'FINANCE_READ', 'FINANCE_MANAGE', 'INSIGHTS_READ', 'CUSTOMERS_READ', 'PRODUCTS_READ', 'INVOICES_READ',
      'PAYMENTS_READ', 'PURCHASES_READ', 'EXPENSES_READ', 'RECEIVABLES_READ', 'PAYABLES_READ', 'MONTHS_CLOSE', 'MONTHS_REOPEN', 'COMPANY_READ',
    ].filter((part) => !without.includes(part)) }),
    http.get(apiUrl('/users/me'), () => ok({ id: 'u1', firstName: 'Ana', lastName: 'Pérez', email: 'ana@example.com' })),
    http.get(apiUrl('/users/me/companies'), () => ok([])),
    http.get(apiUrl('/companies/1/settings'), () => ok(initialCompanySettings(1))),
    http.post(apiUrl('/companies/1/movements'), async ({ request }) => { bodies.push(await request.clone().json()) }),
    ...createReconciliationHandlers({ latencyMs: 0 }), ...createMovementsHandlers({ latencyMs: 0 }),
    ...createAnalyticsHandlers({ latencyMs: 0, now: () => NOW }), ...createReceivablesHandlers({ latencyMs: 0, now: () => NOW }),
    ...createProductsHandlers({ latencyMs: 0 }), ...createCustomersHandlers({ latencyMs: 0 }),
    ...createReportsHandlers({ latencyMs: 0 }), ...createMonthClosingHandlers({ latencyMs: 0 }), ...createTaxFilingHandlers({ latencyMs: 0 }),
    ...createReport606Handlers({ latencyMs: 0 }), ...createSalesTaxReportHandlers({ latencyMs: 0 }), ...createIt1Handlers({ latencyMs: 0 }),
  )
  const store = makeStore()
  store.dispatch(tokenReceived('t'))
  store.dispatch(companySelected(1))
  render(<Provider store={store}><RouterProvider router={createMemoryRouter(routes[0].children ?? [], { initialEntries: [path] })} /></Provider>)
  return bodies
}
/** A category from the test data that the server does not use. */
const DATA = ['Servicios']
const leftInSpanish = (except: Iterable<string> = DATA) => {
  const allowed = new Set(except)
  return allLeftInSpanish().filter((text) => !allowed.has(text))
}
const mainRegion = () => within(screen.getByRole('main'))
const clickButton = async (name: string) => userEvent.click((await mainRegion().findAllByRole('button', { name }))[0])
/** Fees and a charge that is not recorded, as if they had already been imported. */
async function importLines() {
  const fee = mockLedger(1).rows.filter((row) => row.account?.id === BANK && row.date >= '2026-12-01').at(-1)!
  await fetch(apiUrl(`/companies/1/money-accounts/${BANK}/reconciliation/statement-lines/import`), {
    method: 'POST', headers: { Authorization: 'Bearer t', 'Content-Type': 'application/json' },
    body: JSON.stringify({ rows: [[fee.date, `-${fee.amount}`], ['2026-12-20', '-15.00']]
      .map(([date, amount]) => ({ date, description: 'FEE', reference: null, amount, occurrence: 1 })) }),
  })
}
/** The names of the boxes are those of the Oficina Virtual: they are in Spanish. */
function boxNames(): Set<string> {
  const sales = mockSalesIt1('2026-11')
  const it1 = calculateIt1(sales, mockPurchasesIt1('2026-11'), entriesOf(entriesFormValues(sales)))
  return new Set([...PAID_COLUMNS, ...[...it1.annex, ...it1.form, it1.paid].flatMap((text) => [text.title, ...text.boxes.map((box) => box.label)])])
}

it.each([
  ['/movements', 'Income and expenses', 'Net flow'],
  ['/movements?view=flow', 'Income and expenses', 'Expense breakdown'],
  [STATEMENT, 'Bank reconciliation', /^There are no bank lines in this period/],
  [`/movements/reconciliation/import?account=${BANK}`, 'Import bank statement for Banreservas', /^Download the statement from your bank/],
  [`/movements/reconciliation/import?account=${accountIdOf(1, 'CARDS_RECEIVABLE')}`, 'Import bank statement for Card payments to be settled', /^Download the statement from your bank/],
  ['/dashboard', 'Dashboard', 'Best sellers'],
  ['/reports/income-statement', 'Financial reports', 'Profit before tax'],
  ['/reports/cash-flow', 'Financial reports', 'Net change in cash'],
  ['/reports/month-closing', 'Financial reports', /^Once a month is closed/],
  ['/reports/606', 'Financial reports', '606 for November 2026'],
  ['/reports/607', 'Financial reports', '607 for November 2026'],
  ['/reports/it1', 'Financial reports', 'IT-1 for November 2026'],
])('%s is in English', async (path, title, text) => {
  openScreen(path)
  expect(await screen.findByRole('heading', { level: 1, name: title })).toBeTruthy()
  await mainRegion().findAllByText(text)
  await vi.waitFor(() => expect(screen.getByRole('main').querySelector('[class*=keleton], [class*=spinner]')).toBeNull())
  const allowed = path === '/reports/it1' ? boxNames() : path.startsWith('/movements') ? DATA : []
  expect(leftInSpanish(allowed)).toEqual([])
})

it('the 608 is in English', async () => {
  openScreen('/reports/608')
  expect(await screen.findByRole('heading', { name: '608 for November 2026' })).toBeTruthy()
  expect(screen.getByText(/numbers? go(es)? in the file, which must be uploaded to the DGII’s Oficina Virtual by 15\/12\/2026\.$/)).toBeTruthy()
  expect(screen.getByRole('link', { name: 'Tax receipts' }).getAttribute('href')).toBe('/team/receipts')
  expect(leftInSpanish([])).toEqual([])
})

it('without alerts or projection in the plan, the dashboard says so in English', async () => {
  openScreen('/dashboard', ['INSIGHTS_READ'])
  expect(await screen.findByRole('heading', { name: 'Sales forecast and alerts' })).toBeTruthy()
  await clickButton('View monthly table')
  expect(await screen.findByRole('cell', { name: 'Dec 26' })).toBeTruthy()
  expect(leftInSpanish()).toEqual([])
})

it.each([
  ['/movements', '+ New transaction', /^Only record transactions/],
  ['/movements', 'Accounts', /^Cash, bank accounts and card payments/],
  ['/movements', 'View details', 'Recorded by'],
  ['/reports/606', 'Mark as filed', /^606 for November 2026\. Do this after submitting it/],
  ['/reports/month-closing', 'Close month', /^Nobody will be able to record/],
])('in %s, the "%s" dialog is in English', async (path, button, text) => {
  openScreen(path)
  await clickButton(button)
  await within(await screen.findByRole('dialog')).findByText(text)
  expect(leftInSpanish()).toEqual([])
})

it('bank lines are reconciled in English', async () => {
  openScreen(STATEMENT)
  await importLines()
  cleanup()
  openScreen(STATEMENT)
  expect(await mainRegion().findByText('Suggested match')).toBeTruthy()
  expect(mainRegion().getByRole('button', { name: 'Reconcile 1 match' })).toBeTruthy()
  await mainRegion().findByText('Recorded transactions not reconciled')
  expect(leftInSpanish()).toEqual([])
  await clickButton('Find transaction')
  const dialog = within(await screen.findByRole('dialog'))
  await userEvent.click((await dialog.findAllByRole('checkbox'))[0])
  expect(dialog.getByText(/· Difference:/)).toBeTruthy()
  expect(leftInSpanish()).toEqual([])
  await userEvent.click(dialog.getByRole('button', { name: 'Cancel' }))
  await clickButton('Delete unreconciled lines')
  expect(await screen.findByText(/^2 unreconciled bank lines between 01\/12\/2026 and 23\/12\/2026 will be deleted\./)).toBeTruthy()
})

it('the category is shown in English and saved in Spanish', async () => {
  const bodies = openScreen('/movements')
  await clickButton('+ New transaction')
  const dialog = within(await screen.findByRole('dialog'))
  await userEvent.selectOptions(dialog.getByLabelText(/^Type/), 'Expense')
  await userEvent.selectOptions(dialog.getByLabelText(/^Category/), 'Bank fees')
  await userEvent.type(dialog.getByLabelText(/^Description/), 'Monthly fee')
  await dialog.findByRole('option', { name: 'Banreservas' })
  await userEvent.selectOptions(dialog.getByLabelText(/^From account/), 'Banreservas')
  await userEvent.type(dialog.getByLabelText(/^Amount/), '50')
  await userEvent.click(dialog.getByRole('button', { name: 'Record transaction' }))
  expect(await screen.findByText(/^Transaction MOV-\d+ recorded$/)).toBeTruthy()
  expect(bodies).toMatchObject([{ category: 'BANK_FEES', concept: 'Monthly fee' }])
})

it('a movement is shown in English and printed in Spanish', async () => {
  openScreen('/movements')
  await userEvent.click(within((await mainRegion().findAllByText(/^Payment for FAC-/))[0].closest('tr')!).getByRole('button', { name: 'View details' }))
  const dialog = await screen.findByRole('dialog')
  await within(dialog).findByText('Recorded by')
  const dialogText = () => dialog.textContent
  expect(dialogText()).toMatch(/Transaction details.*Payment for FAC-.*Customer payments/)
  window.dispatchEvent(new Event('beforeprint'))
  expect(dialogText()).toMatch(/Detalle del movimiento.*Cobro de FAC-.*Ingreso.*Categoría.*Cobros de clientes.*Registrado por/)
  window.dispatchEvent(new Event('afterprint'))
  await within(dialog).findByText('Transaction details')
})

it('only what the server wrote is translated', () => {
  const manual = Object.values(MANUAL_CATEGORIES).flat()
  expect(manual.map((current) => categoryLabel(current))).toEqual(['Owner contributions', 'Loan received', 'Bank interest', 'Other income',
    'Owner withdrawals', 'Loan repayment', 'Bank fees', 'Tax payments', 'Other expenses'])
  const describeConcept = (conceptCode: 'COLLECTION' | 'CASH_SALE' | 'REFUND' | 'DEBIT_NOTE' | 'PAYMENT', sourceNumber: string) =>
    conceptLabel({ concept: null, conceptCode, sourceNumber })
  expect([describeConcept('COLLECTION', 'FAC-1'), describeConcept('CASH_SALE', 'FAC-1'), describeConcept('REFUND', 'FAC-1'), describeConcept('DEBIT_NOTE', 'CMP-1'), describeConcept('PAYMENT', 'CMP-1')])
    .toEqual(['Payment for FAC-1', 'Cash sale', 'Refund for FAC-1', 'Debit note for CMP-1', 'Payment for CMP-1'])
  expect(conceptLabel({ concept: 'Pago de CMP-1', conceptCode: null, sourceNumber: null })).toBe('Pago de CMP-1')
  expect(monthLabel('2026-01')).toBe('January 2026')
})

it('a bank statement in Spanish or in English yields the same data, and no name stands for two columns', () => {
  const readImportRow = (cells: Record<string, string>) => {
    const { rows: [row], ignored } = readContent([Object.keys(cells), Object.values(cells)].map((current, index) => ({ number: index + 1, cells: current })), STATEMENT_COLUMNS)
    expect(ignored).toEqual([])
    return statementImport.parse(row.values)
  }
  const spanish = readImportRow({ 'Fecha posteo': '05/12/2026', Concepto: 'LUZ', 'No. cheque': '12', Retiros: '475.25', Depósitos: '' })
  expect(spanish).toMatchObject({ request: { date: '2026-12-05', description: 'LUZ', reference: '12', amount: '-475.25' } })
  expect(readImportRow({ 'Posting date': '05/12/2026', Details: 'LUZ', 'Check number': '12', Withdrawals: '475.25', Deposits: '' })).toEqual(spanish)

  const [sheet, help] = templateSheets('Sheet', STATEMENT_COLUMNS)
  expect(readImportRow(Object.fromEntries(sheet.columns.map((column, index) => [column.header, help.rows?.[index][3] ?? ''])))).toMatchObject({ request: { description: 'Cash deposit' } })
  const names = STATEMENT_COLUMNS.flatMap((importColumn) => [...new Set([importColumn.header, ...importColumn.aliases ?? []].map(normalizeForMatching))])
  expect(names.filter((name, index) => names.indexOf(name) !== index)).toEqual([])
})
