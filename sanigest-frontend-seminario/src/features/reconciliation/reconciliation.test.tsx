// @vitest-environment jsdom
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { routes } from '@/app/router'
import { makeStore } from '@/app/store'
import { tokenReceived } from '@/features/auth/authSlice'
import { companySelected } from '@/features/company/activeCompanySlice'
import { FILE_LABEL } from '@/features/data-import/model/texts'
import { VOID_LABEL } from '@/features/movements/MovementDetailModal'
import { SUBMIT_LABEL } from '@/features/movements/NewMovementModal'
import { accountIdOf, createMovementsHandlers, mockLedger, resetMovementsMock } from '@/mocks/movements'
import { createReconciliationHandlers, resetReconciliationMock } from '@/mocks/reconciliation'
import { fromCents, signedCents } from '@/shared/lib/decimal'
import { writeXlsx, XLSX_TYPE } from '@/shared/lib/xlsx/writeXlsx'
import { apiUrl, fail, ok, permissionsHandler, server } from '@/test/server'
import { CONFLICT } from './model/format'
import { AMOUNT_REQUIRED, BOTH_AMOUNTS, parseStatement } from './model/statementImport'
import { isTooLong, periodOf } from './model/types'
import { CHOOSE_TITLE, REGISTER_LABEL } from './ReconcileModal'
import { DELETE_LABEL, IMPORT_LABEL, NO_LINES, NOT_INCLUDED, NOTHING_PENDING, RANGE_ERROR, TOO_LONG } from './ReconciliationPage'

/** Hoy: 23/12/2026 en Santo Domingo. Banreservas tiene comisiones manuales de importes distintos. */
const NOW = new Date('2026-12-23T15:00:00Z')
const BANK = accountIdOf(1, 'BANRESERVAS')
const PATH = `/movements/reconciliation?account=${BANK}&from=2026-12-01&to=2026-12-23`
const VIEWER = ['FINANCE_READ', 'COMPANY_READ']
const ACCOUNTANT = [...VIEWER, 'FINANCE_MANAGE']

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => {
  vi.useFakeTimers({ toFake: ['Date'] })
  vi.setSystemTime(NOW)
  vi.stubEnv('VITE_FEATURE_MOVEMENTS', 'true')
})
afterEach(() => {
  server.resetHandlers()
  resetMovementsMock()
  resetReconciliationMock()
  vi.unstubAllEnvs()
  vi.useRealTimers()
})
afterAll(() => server.close())

function setup(entry = PATH, { permissions = ACCOUNTANT, included = true } = {}) {
  server.use(
    permissionsHandler({ 1: permissions }),
    http.get(apiUrl('/users/me'), () => ok({ id: 'u1', firstName: 'Ana', lastName: 'Pérez', email: 'ana@example.com' })),
    http.get(apiUrl('/users/me/companies'), () => ok([
      { companyId: 1, companyName: 'Empresa 1', membershipId: 'm-1', role: 'ACCOUNTANT', membershipStatus: 'ACTIVE', joinedAt: null },
    ])),
    ...createReconciliationHandlers({ latencyMs: 0, included }),
    ...createMovementsHandlers({ latencyMs: 0 }),
  )
  const store = makeStore()
  store.dispatch(tokenReceived('t'))
  store.dispatch(companySelected(1))
  const router = createMemoryRouter(routes[0].children ?? [], { initialEntries: [entry] })
  render(<Provider store={store}><RouterProvider router={router} /></Provider>)
  return { router, user: userEvent.setup() }
}

/** Las comisiones del banco en diciembre, de la más reciente a la más antigua. */
const fees = () => mockLedger(1).rows.filter((m) => m.account?.id === BANK && m.date >= '2026-12-01').reverse()
/** Carga líneas en el mock por la API, como si ya se hubieran importado. */
async function imported(rows: [date: string, description: string, amount: string][]) {
  await fetch(apiUrl(`/companies/1/money-accounts/${BANK}/reconciliation/statement-lines/import`), {
    method: 'POST', headers: { Authorization: 'Bearer t', 'Content-Type': 'application/json' },
    body: JSON.stringify({ rows: rows.map(([date, description, amount]) => ({ date, description, reference: null, amount, occurrence: 1 })) }),
  })
}
const card = (label: string) => screen.getByText(label, { selector: 'small' }).nextElementSibling?.textContent
const table = () => screen.findByRole('table', { name: 'Líneas del estado de cuenta' })
const rowOf = async (text: string) => (await within(await table()).findByText(text)).closest('tr') as HTMLElement
const button = (row: HTMLElement, name: string) => within(row).getByRole('button', { name })

describe('importar el estado de cuenta', () => {
  it('desde ingresos y egresos: revisa, registra y muestra el período del archivo con sus coincidencias', async () => {
    const { user, router } = setup('/movements')
    const [fee] = fees()
    await user.click(await screen.findByRole('link', { name: 'Conciliación bancaria' }))
    await user.selectOptions(await screen.findByLabelText('Cuenta'), BANK)
    expect(await screen.findByText(NO_LINES)).toBeTruthy()
    expect(card('Neto según el banco')).toBe('—')
    await user.click(await screen.findByRole('link', { name: IMPORT_LABEL }))
    await screen.findByRole('heading', { name: 'Importar estado de cuenta de Banreservas' })

    const [y, m, d] = fee.date.split('-')
    const headers = ['Fecha', 'Descripción', 'Débito', 'Crédito', 'Balance'].map((header) => ({ header, width: 10 }))
    const date = `${d}/${m}/${y}`
    const rows = [[date, 'COMISION', fee.amount, '0.00', '1'], ['20/11/2026', 'CARGO', '15.00', '', '1'], ['20/11/2026', 'CARGO', '15.00', '', '1'],
      [date, 'BALANCE INICIAL', '', '', '1']]
    await user.upload(screen.getByLabelText(FILE_LABEL), new File([writeXlsx([{ name: 'Datos', columns: headers, rows }])], 'a.xlsx', { type: XLSX_TYPE }))
    const review = await screen.findByRole('table', { name: 'Contenido del archivo' })
    expect(within(review).getAllByText('Por registrar')).toHaveLength(3)
    expect(within(review).getByText(new RegExp(AMOUNT_REQUIRED))).toBeTruthy()
    await user.click(screen.getByRole('button', { name: 'Importar 3 líneas' }))
    await user.click(await screen.findByRole('link', { name: 'Ver líneas' }))

    expect(router.state.location.search).toBe(`?account=${BANK}&from=2026-11-20&to=${fee.date}`)
    expect(within(await rowOf('COMISION')).getByText('Coincidencia propuesta')).toBeTruthy()
    expect(card('Líneas por conciliar')).toBe('3')
    expect(within(await table()).getAllByText('Sin coincidencia')).toHaveLength(2)
  })

  it('lee débito, crédito o monto con signo', () => {
    const parse = (values: object) => parseStatement({ date: '05/12/2026 10:33', description: ' Pago  de   luz ', reference: '', debit: '', credit: '', amount: '', ...values }, '2026-12-23')
    const amount = (values: object) => { const read = parse(values); return 'request' in read ? read.request.amount : read.errors }
    expect(parse({ debit: '1,250.5' })).toEqual({ request: { date: '2026-12-05', description: 'Pago de luz', reference: null, amount: '-1250.50', occurrence: 1 } })
    expect(amount({ debit: '-25' })).toBe('-25.00')
    expect(amount({ debit: '0', credit: '30' })).toBe('30.00')
    expect(['-25', '(25.00)', '25.00-', 'RD$ 25'].map((text) => amount({ amount: text }))).toEqual(['-25.00', '-25.00', '-25.00', '25.00'])
    expect(amount({})).toEqual({ amount: AMOUNT_REQUIRED })
    expect(amount({ debit: '1', credit: '2' })).toEqual({ debit: BOTH_AMOUNTS })
    expect(Object.keys(amount({ amount: 'x', date: '24/12/2026' }) as object).sort()).toEqual(['amount', 'date'])
  })

  it('el período cabe en lo que admite el servidor', () => {
    expect(periodOf([])).toBeNull()
    expect(periodOf(['2026-12-05', '2026-11-30'])).toEqual({ from: '2026-11-30', to: '2026-12-05' })
    const long = periodOf(['2025-01-01', '2026-04-30'])
    expect(long && isTooLong(long)).toBe(false)
    expect([isTooLong({ from: '2026-01-01', to: '2026-03-31' }), isTooLong({ from: '2026-01-01', to: '2026-04-01' }),
      isTooLong({ from: '2026-11-30', to: '2027-02-28' })]).toEqual([false, true, true])
  })
})

describe('conciliar', () => {
  it('confirma la coincidencia, impide anular el movimiento y se deshace', async () => {
    const { user, router } = setup()
    const [fee] = fees()
    await imported([[fee.date, 'COMISION', `-${fee.amount}`]])
    await user.click(button(await rowOf('COMISION'), 'Conciliar'))
    expect(await screen.findByText(NOTHING_PENDING)).toBeTruthy()
    expect(card('Líneas por conciliar')).toBe('0')

    await router.navigate('/movements')
    await user.click(within((await screen.findByText(fee.number)).closest('tr') as HTMLElement).getByRole('button', { name: 'Ver detalle' }))
    await user.click(await screen.findByRole('button', { name: VOID_LABEL }))
    await user.type(screen.getByLabelText(/Motivo/), 'Duplicado')
    await user.click(screen.getByRole('button', { name: 'Anular movimiento' }))
    expect(await screen.findByText(/Está conciliado con el banco/)).toBeTruthy()

    await router.navigate(`${PATH}&status=RECONCILED`)
    const row = await rowOf('COMISION')
    expect(within(row).getByText(new RegExp(fee.number))).toBeTruthy()
    await user.click(button(row, 'Deshacer'))
    expect(await screen.findByText('No hay líneas conciliadas en este período.')).toBeTruthy()
  })

  it('concilia de una vez todas las coincidencias', async () => {
    const { user } = setup()
    const [first, second] = fees()
    await imported([[first.date, 'UNA', `-${first.amount}`], [second.date, 'DOS', `-${second.amount}`], ['2026-12-20', 'OTRA', '-1.00']])
    await user.click(await screen.findByRole('button', { name: 'Conciliar 2 coincidencias' }))
    await waitFor(() => expect(card('Líneas por conciliar')).toBe('1'))
    expect(screen.queryByRole('button', { name: /^Conciliar \d/ })).toBeNull()
  })

  it('una línea puede agrupar varios movimientos, solo si suman su importe', async () => {
    const { user } = setup()
    const [first, second] = fees()
    const total = fromCents(signedCents(first.amount) + signedCents(second.amount))
    await imported([[first.date, 'LOTE', `-${total}`]])
    await user.click(button(await rowOf('LOTE'), 'Buscar movimiento'))
    const dialog = screen.getByRole('dialog', { name: CHOOSE_TITLE })
    const confirm = within(dialog).getByRole('button', { name: 'Conciliar' }) as HTMLButtonElement
    await user.click(await within(dialog).findByRole('checkbox', { name: new RegExp(first.number) }))
    expect(within(dialog).getByText(/Diferencia: − RD\$/)).toBeTruthy()
    expect(confirm.disabled).toBe(true)
    // Lo elegido no se pierde al buscar otro.
    await user.type(within(dialog).getByRole('searchbox'), second.number)
    await waitFor(() => expect(within(dialog).getAllByRole('checkbox')).toHaveLength(2))
    await user.click(within(dialog).getByRole('checkbox', { name: new RegExp(second.number) }))
    expect(confirm.disabled).toBe(false)
    await user.click(confirm)
    expect(await screen.findByText(NOTHING_PENDING)).toBeTruthy()
  })

  it('registra el movimiento que faltaba con los datos del banco y lo concilia', async () => {
    const { user } = setup()
    await imported([['2026-12-10', 'IMPUESTO 0.15%', '-37.50']])
    await user.click(button(await rowOf('IMPUESTO 0.15%'), 'Buscar movimiento'))
    await user.click(screen.getByRole('button', { name: REGISTER_LABEL }))
    const dialog = screen.getByRole('dialog', { name: 'Nuevo movimiento' })
    await waitFor(() => expect((within(dialog).getByLabelText(/Cuenta de origen/) as HTMLSelectElement).selectedOptions[0].text).toBe('Banreservas'))
    expect((within(dialog).getByLabelText(/Concepto/) as HTMLInputElement).value).toBe('IMPUESTO 0.15%')
    await user.click(within(dialog).getByRole('button', { name: SUBMIT_LABEL }))
    expect(await screen.findByText(/^Movimiento MOV-\d+ registrado y conciliado$/)).toBeTruthy()
    expect(await screen.findByText(NOTHING_PENDING)).toBeTruthy()
    expect(mockLedger(1).rows.at(-1)).toMatchObject({ type: 'EXPENSE', date: '2026-12-10', amount: '37.50', reference: 'Estado de cuenta 10/12/2026' })
  })

  it('si otra persona se adelantó, avisa y actualiza la lista', async () => {
    const { user } = setup()
    const [fee] = fees()
    await imported([[fee.date, 'COMISION', `-${fee.amount}`]])
    const row = await rowOf('COMISION')
    let reads = 0
    server.use(
      http.put(apiUrl('/companies/1/money-accounts/:id/reconciliation/statement-lines/:line/movements'), () => fail(409)),
      http.get(apiUrl('/companies/1/money-accounts/:id/reconciliation'), () => { reads += 1 }),
    )
    await user.click(button(row, 'Conciliar'))
    expect(await screen.findByText(CONFLICT)).toBeTruthy()
    await waitFor(() => expect(reads).toBe(1))
  })

  it('elimina las líneas sin conciliar tras confirmarlo', async () => {
    const { user } = setup()
    await imported([['2026-12-10', 'EQUIVOCADA', '-1.00']])
    await rowOf('EQUIVOCADA')
    await user.click(screen.getByRole('button', { name: DELETE_LABEL }))
    await user.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Eliminar' }))
    expect(await screen.findByText(NO_LINES)).toBeTruthy()
    expect(screen.getByText('Se eliminó 1 línea')).toBeTruthy()
  })
})

describe('acceso y período', () => {
  it('quien solo consulta no puede importar ni conciliar', async () => {
    const { router } = setup(PATH, { permissions: VIEWER })
    await imported([['2026-12-10', 'CARGO', '-1.00']])
    const row = await rowOf('CARGO')
    expect(within(row).queryByRole('button')).toBeNull()
    expect(screen.queryByRole('link', { name: IMPORT_LABEL })).toBeNull()
    await router.navigate(`/movements/reconciliation/import?account=${BANK}`)
    await waitFor(() => expect(screen.queryByRole('heading', { name: /acceso/i })).toBeTruthy())
  })

  it('sin el plan Pro lo explica y no ofrece nada', async () => {
    setup(PATH, { included: false })
    expect(await screen.findByText(NOT_INCLUDED)).toBeTruthy()
    expect(screen.queryByRole('link', { name: IMPORT_LABEL })).toBeNull()
  })

  it.each([['from=2026-12-20&to=2026-12-01', RANGE_ERROR], ['from=2026-01-01&to=2026-12-01', TOO_LONG]])('%s no llega al servidor', async (dates, message) => {
    setup(`/movements/reconciliation?account=${BANK}&${dates}`)
    expect(await screen.findByText(message)).toBeTruthy()
  })

  it('una caja o una cuenta desconocida no tienen estado de cuenta', async () => {
    setup(`/movements/reconciliation/import?account=${accountIdOf(1, 'GENERAL_CASH')}`)
    expect(await screen.findByRole('heading', { name: /no encontrada/i })).toBeTruthy()
  })
})
