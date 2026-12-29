// @vitest-environment jsdom
import { cleanup, render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterAll, afterEach, beforeAll, beforeEach, expect, it, vi } from 'vitest'
import { routes } from '@/app/router'
import { makeStore } from '@/app/store'
import { tokenReceived } from '@/features/auth/authSlice'
import { companySelected } from '@/features/company/activeCompanySlice'
import { initialCompanySettings } from '@/features/company-settings/support/companySettingsBackend'
import { fold, readContent, templateSheets } from '@/features/data-import/model/columns'
import { SERIES_LABELS } from '@/features/fiscal-sequences/types'
import { categoryLabel, conceptLabel, MANUAL_CATEGORIES } from '@/features/movements/model/serverTexts'
import { STATEMENT_COLUMNS, statementImport } from '@/features/reconciliation/model/statementImport'
import { calculateIt1, entriesFormValues, entriesOf, PAID_COLUMNS } from '@/features/reports/model/it1'
import { monthLabel } from '@/features/reports/model/monthClosing'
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

/** Ingresos y egresos, conciliación, dashboard y reportes en inglés; lo que se guarda y lo que se imprime, en español. */

// El idioma se fija al cargar los módulos: se elige antes de los `import`.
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

function open(path: string, without: string[] = []) {
  const bodies: unknown[] = []
  server.use(
    permissionsHandler({ 1: [
      'REPORTS_READ', 'REPORTS_EXPORT', 'FINANCE_READ', 'FINANCE_MANAGE', 'INSIGHTS_READ', 'CUSTOMERS_READ', 'PRODUCTS_READ', 'INVOICES_READ',
      'PAYMENTS_READ', 'PURCHASES_READ', 'EXPENSES_READ', 'RECEIVABLES_READ', 'PAYABLES_READ', 'MONTHS_CLOSE', 'MONTHS_REOPEN', 'COMPANY_READ',
    ].filter((p) => !without.includes(p)) }),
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
/** Una categoría de los datos de prueba que el servidor no usa. */
const DATA = ['Servicios']
const leftInSpanish = (except: Iterable<string> = DATA) => {
  const allowed = new Set(except)
  return allLeftInSpanish().filter((text) => !allowed.has(text))
}
const main = () => within(screen.getByRole('main'))
const click = async (name: string) => userEvent.click((await main().findAllByRole('button', { name }))[0])
/** Comisiones y un cargo que no está registrado, como si ya se hubieran importado. */
async function importLines() {
  const fee = mockLedger(1).rows.filter((m) => m.account?.id === BANK && m.date >= '2026-12-01').at(-1)!
  await fetch(apiUrl(`/companies/1/money-accounts/${BANK}/reconciliation/statement-lines/import`), {
    method: 'POST', headers: { Authorization: 'Bearer t', 'Content-Type': 'application/json' },
    body: JSON.stringify({ rows: [[fee.date, `-${fee.amount}`], ['2026-12-20', '-15.00']]
      .map(([date, amount]) => ({ date, description: 'FEE', reference: null, amount, occurrence: 1 })) }),
  })
}
/** Los nombres de las casillas son los de la Oficina Virtual: van en español. */
function boxNames(): Set<string> {
  const sales = mockSalesIt1('2026-11')
  const it1 = calculateIt1(sales, mockPurchasesIt1('2026-11'), entriesOf(entriesFormValues(sales)))
  return new Set([...PAID_COLUMNS, ...[...it1.annex, ...it1.form, it1.paid].flatMap((s) => [s.title, ...s.boxes.map((b) => b.label)])])
}

it.each([
  ['/movements', 'Income and expenses', 'Net flow'],
  ['/movements?view=flow', 'Income and expenses', 'Expense breakdown'],
  [STATEMENT, 'Bank reconciliation', /^There are no bank lines in this period/],
  [`/movements/reconciliation/import?account=${BANK}`, 'Import bank statement for Banreservas', /^Download the statement from your bank/],
  ['/dashboard', 'Dashboard', 'Best sellers'],
  ['/reports/income-statement', 'Financial reports', 'Profit before tax'],
  ['/reports/cash-flow', 'Financial reports', 'Net change in cash'],
  ['/reports/month-closing', 'Financial reports', /^Once a month is closed/],
  ['/reports/606', 'Financial reports', '606 for November 2026'],
  ['/reports/607', 'Financial reports', '607 for November 2026'],
  ['/reports/it1', 'Financial reports', 'IT-1 for November 2026'],
])('%s está en inglés', async (path, title, text) => {
  open(path)
  expect(await screen.findByRole('heading', { level: 1, name: title })).toBeTruthy()
  await main().findAllByText(text)
  await vi.waitFor(() => expect(screen.getByRole('main').querySelector('[class*=keleton], [class*=spinner]')).toBeNull())
  const allowed = path === '/reports/it1' ? boxNames() : path.startsWith('/movements') ? DATA : []
  expect(leftInSpanish(allowed)).toEqual([])
})

it('el 608 está en inglés, salvo lo de Comprobantes fiscales, que aún no se tradujo', async () => {
  open('/reports/608')
  expect(await screen.findByRole('heading', { name: '608 for November 2026' })).toBeTruthy()
  expect(screen.getByText(/numbers? go(es)? in the file, which must be uploaded to the DGII’s Oficina Virtual by 15\/12\/2026\.$/)).toBeTruthy()
  expect(screen.getByRole('link', { name: 'Tax receipts' }).getAttribute('href')).toBe('/team/receipts')
  expect(leftInSpanish(Object.values(SERIES_LABELS))).toEqual([])
})

it('sin alertas ni proyección en el plan, el dashboard lo dice en inglés', async () => {
  open('/dashboard', ['INSIGHTS_READ'])
  expect(await screen.findByRole('heading', { name: 'Sales forecast and alerts' })).toBeTruthy()
  await click('View monthly table')
  expect(await screen.findByRole('cell', { name: 'Dec 26' })).toBeTruthy()
  expect(leftInSpanish()).toEqual([])
})

it.each([
  ['/movements', '+ New transaction', /^Only record transactions/],
  ['/movements', 'Accounts', /^Cash, bank accounts and card payments/],
  ['/movements', 'View details', 'Recorded by'],
  ['/reports/606', 'Mark as filed', /^606 for November 2026\. Do this after submitting it/],
  ['/reports/month-closing', 'Close month', /^Nobody will be able to record/],
])('en %s, la ventana de "%s" está en inglés', async (path, button, text) => {
  open(path)
  await click(button)
  await within(await screen.findByRole('dialog')).findByText(text)
  expect(leftInSpanish()).toEqual([])
})

it('las líneas del banco se concilian en inglés', async () => {
  open(STATEMENT)
  await importLines()
  cleanup()
  open(STATEMENT)
  expect(await main().findByText('Suggested match')).toBeTruthy()
  expect(main().getByRole('button', { name: 'Reconcile 1 match' })).toBeTruthy()
  await main().findByText('Recorded transactions not reconciled')
  expect(leftInSpanish()).toEqual([])
  await click('Find transaction')
  const dialog = within(await screen.findByRole('dialog'))
  await userEvent.click((await dialog.findAllByRole('checkbox'))[0])
  expect(dialog.getByText(/· Difference:/)).toBeTruthy()
  expect(leftInSpanish()).toEqual([])
  await userEvent.click(dialog.getByRole('button', { name: 'Cancel' }))
  await click('Delete unreconciled lines')
  expect(await screen.findByText(/^2 unreconciled bank lines between 01\/12\/2026 and 23\/12\/2026 will be deleted\./)).toBeTruthy()
})

it('la categoría se ve en inglés y se guarda en español', async () => {
  const bodies = open('/movements')
  await click('+ New transaction')
  const dialog = within(await screen.findByRole('dialog'))
  await userEvent.selectOptions(dialog.getByLabelText(/^Type/), 'Expense')
  await userEvent.selectOptions(dialog.getByLabelText(/^Category/), 'Bank fees')
  await userEvent.type(dialog.getByLabelText(/^Description/), 'Monthly fee')
  await dialog.findByRole('option', { name: 'Banreservas' })
  await userEvent.selectOptions(dialog.getByLabelText(/^From account/), 'Banreservas')
  await userEvent.type(dialog.getByLabelText(/^Amount/), '50')
  await userEvent.click(dialog.getByRole('button', { name: 'Record transaction' }))
  expect(await screen.findByText(/^Transaction MOV-\d+ recorded$/)).toBeTruthy()
  expect(bodies).toMatchObject([{ category: 'Comisiones bancarias', concept: 'Monthly fee' }])
})

it('un movimiento se ve en inglés y se imprime en español', async () => {
  open('/movements')
  await userEvent.click(within((await main().findAllByText(/^Payment for FAC-/))[0].closest('tr')!).getByRole('button', { name: 'View details' }))
  const dialog = await screen.findByRole('dialog')
  await within(dialog).findByText('Recorded by')
  const text = () => dialog.textContent
  expect(text()).toMatch(/Transaction details.*Payment for FAC-.*Customer payments/)
  window.dispatchEvent(new Event('beforeprint'))
  expect(text()).toMatch(/Detalle del movimiento.*Cobro de FAC-.*Ingreso.*Categoría.*Cobros de clientes.*Registrado por/)
  window.dispatchEvent(new Event('afterprint'))
  await within(dialog).findByText('Transaction details')
})

it('solo se traduce lo que puso el servidor', () => {
  const manual = Object.values(MANUAL_CATEGORIES).flat()
  expect(manual.map((c) => categoryLabel(c))).toEqual(['Owner contributions', 'Loan received', 'Bank interest', 'Other income',
    'Owner withdrawals', 'Loan repayment', 'Bank fees', 'Tax payments', 'Other expenses'])
  expect(categoryLabel('Una nueva')).toBe('Una nueva')
  const concepts = ['Cobro de FAC-1', 'Venta de contado', 'Devolución de FAC-1', 'Nota de débito de CMP-1', 'Pago de CMP-1', 'Pago de la luz de enero']
  expect(concepts.map((concept) => conceptLabel({ origin: 'COLLECTION', concept })))
    .toEqual(['Payment for FAC-1', 'Cash sale', 'Refund for FAC-1', 'Debit note for CMP-1', 'Payment for CMP-1', 'Pago de la luz de enero'])
  expect(conceptLabel({ origin: 'MANUAL', concept: 'Pago de deuda' })).toBe('Pago de deuda')
  expect(monthLabel('2026-01')).toBe('January 2026')
})

it('un estado de cuenta en español o en inglés da los mismos datos, y ningún nombre vale para dos columnas', () => {
  const read = (cells: Record<string, string>) => {
    const { rows: [row], ignored } = readContent([Object.keys(cells), Object.values(cells)].map((c, i) => ({ number: i + 1, cells: c })), STATEMENT_COLUMNS)
    expect(ignored).toEqual([])
    return statementImport.parse(row.values)
  }
  const spanish = read({ 'Fecha posteo': '05/12/2026', Concepto: 'LUZ', 'No. cheque': '12', Retiros: '475.25', Depósitos: '' })
  expect(spanish).toMatchObject({ request: { date: '2026-12-05', description: 'LUZ', reference: '12', amount: '-475.25' } })
  expect(read({ 'Posting date': '05/12/2026', Details: 'LUZ', 'Check number': '12', Withdrawals: '475.25', Deposits: '' })).toEqual(spanish)

  const [sheet, help] = templateSheets('Sheet', STATEMENT_COLUMNS)
  expect(read(Object.fromEntries(sheet.columns.map((c, i) => [c.header, help.rows?.[i][3] ?? ''])))).toMatchObject({ request: { description: 'Cash deposit' } })
  const names = STATEMENT_COLUMNS.flatMap((c) => [...new Set([c.header, ...c.aliases ?? []].map(fold))])
  expect(names.filter((name, i) => names.indexOf(name) !== i)).toEqual([])
})
