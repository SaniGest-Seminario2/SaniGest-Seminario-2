// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { File as NodeFile } from 'node:buffer'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { routes } from '@/test/routes'
import { makeStore } from '@/store/store'
import { tokenReceived } from '@/store/slices/authSlice'
import { companySelected } from '@/store/slices/activeCompanySlice'
import { REFERENCE_REQUIRED } from '@/schemas/sharedLedger'
import { accountIdOf, createMovementsHandlers, movementIdOf, MOVEMENTS_SEED, resetMovementsMock, sourceIdOf } from '@/mocks/movements'
import { DATE_IN_FUTURE } from '@/shared/forms/decimalFields'
import { tooManyRowsMessage } from '@/shared/lib/csv'
import { apiUrl, fail, ok, permissionsHandler, server } from '@/test/server'
import { CSV_FILE } from '@/apis/movements/movementsApi'
import { ALREADY_VOIDED, ATTACH, FILE_LABEL, MOCK_ORIGIN_HINT, NO_ACCOUNT, NO_SUPPORT, OPEN_ORIGIN, REPLACE, VOID_LABEL, VOID_UNCERTAIN, EXPENSES_TITLE, FILTERED_NOTE, FLOW_TITLE, NO_CHART_DATA, ACCOUNTS_TITLE, ADD_ACCOUNT, DUPLICATE_ACCOUNT, NO_ACCOUNT_BALANCE, ACCOUNTS_LABEL, EMPTY, EXPORT_LABEL, MOCK_BADGE, NEW_LABEL, NEW_NOTE, SUBMIT_LABEL, UNCERTAIN } from '@/constants/movements'
import { BEFORE_BALANCES, NO_STARTING_BALANCES, ONLY_DATES, VOIDED } from '@/services/movements/format'
import { SAME_ACCOUNT } from '@/schemas/movements'
import { categoryLabel } from '@/services/movements/labels'
import { MANUAL_CATEGORIES, type MovementDetail, type MovementsPageData } from '@/types/movements'

/** Income and expenses on the real routes, with the menu and the mock. Today: Wednesday 23/12/2026 in Santo Domingo. */

const NOW = new Date('2026-12-23T15:00:00Z')
const LIST_URL = apiUrl('/companies/1/movements')
const VIEWER = ['FINANCE_READ', 'RECEIVABLES_READ', 'PAYABLES_READ']
const ACCOUNTANT = [...VIEWER, 'FINANCE_MANAGE', 'REPORTS_EXPORT']

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => {
  // Only `Date`: the timers (debounce, MSW) are still real.
  vi.useFakeTimers({ toFake: ['Date'] })
  vi.setSystemTime(NOW)
  vi.stubEnv('VITE_FEATURE_MOVEMENTS', 'true')
  vi.stubEnv('VITE_FEATURE_RECEIVABLES', 'true')
  vi.stubEnv('VITE_FEATURE_PAYABLES', 'true')
})
afterEach(() => {
  server.resetHandlers()
  resetMovementsMock()
  vi.unstubAllEnvs()
  vi.useRealTimers()
  vi.restoreAllMocks()
})
afterAll(() => server.close())

function setup(entry = '/movements', { permissions = ACCOUNTANT, extra = 0 } = {}) {
  server.use(
    permissionsHandler({ 1: permissions }),
    http.get(apiUrl('/users/me'), () => ok({ id: 'u1', firstName: 'Ana', lastName: 'Pérez', email: 'ana@example.com' })),
    http.get(apiUrl('/users/me/companies'), () => ok([
      { companyId: 1, companyName: 'Empresa 1', membershipId: 'm-1', role: 'ACCOUNTANT', membershipStatus: 'ACTIVE', joinedAt: '2026-01-10T14:00:00Z' },
    ])),
    ...createMovementsHandlers({ latencyMs: 0, extra }),
  )
  const store = makeStore()
  store.dispatch(tokenReceived('t'))
  store.dispatch(companySelected(1))
  const router = createMemoryRouter(routes[0].children ?? [], { initialEntries: [entry] })
  render(<Provider store={store}><RouterProvider router={router} /></Provider>)
  return { router, user: userEvent.setup() }
}

/** Records the URLs requested from the list without answering: `setup`'s mock still answers. */
function captureRequests(): URL[] {
  const urls: URL[] = []
  server.use(http.get(LIST_URL, ({ request }) => { urls.push(new URL(request.url)) }))
  return urls
}

const showFlow = (user: ReturnType<typeof userEvent.setup>) => user.click(screen.getByRole('button', { name: FLOW_TITLE }))
const rows = () => screen.getAllByRole('row').slice(1)
const ready = () => screen.findByText(/^Mostrando \d+ movimientos$/)
const card = (label: string) => screen.getByText(label, { selector: 'small' }).nextElementSibling?.textContent
const select = (label: string) => screen.getByLabelText(label) as HTMLSelectElement
const optionsOf = (el: HTMLSelectElement) => [...el.options].map((o) => o.text)
const dialog = () => screen.getByRole('dialog')
const field = (label: string | RegExp) => within(dialog()).getByLabelText(label) as HTMLInputElement

const pageData = (changes: Partial<MovementsPageData['summary']> = {}): MovementsPageData => ({
  items: [{
    id: movementIdOf(1, 0), number: 'REC-900024', date: '2026-12-23', concept: 'Cobro', conceptCode: null, sourceNumber: null, category: 'CUSTOMER_PAYMENT', type: 'INCOME',
    origin: 'COLLECTION', method: 'CASH', amount: '1.00', voided: false,
  }],
  page: 0, size: 20, totalElements: 77, totalPages: 4,
  summary: {
    income: '9999.99', expense: '1234.56', net: '8765.43', openingBalance: '100.00', closingBalance: '8865.43',
    byDay: [{ day: '2026-12-20', income: '400.00', expense: '100.00' }], expensesByCategory: [{ category: 'RENT', total: '1234.56' }],
    categories: ['RENT', 'CUSTOMER_PAYMENT'], ...changes,
  },
})

describe('list', () => {
  it('header, mockup columns, count and no test notice with the real backend', async () => {
    setup()
    expect(await screen.findByRole('heading', { name: 'Ingresos y egresos', level: 1 })).toBeTruthy()
    expect(screen.getByText('Consulta las entradas y salidas efectivas de dinero.')).toBeTruthy()
    expect(await screen.findByText('Mostrando 20 movimientos')).toBeTruthy()
    expect(screen.getAllByRole('columnheader').map((h) => h.textContent))
      .toEqual(['Referencia', 'Fecha', 'Concepto', 'Categoría', 'Origen', 'Medio', 'Importe', 'Acciones'])
    expect(card('Movimientos')).toBe(String(MOVEMENTS_SEED))
    expect(screen.queryByText(MOCK_BADGE)).toBeNull()
  })

  it('amount with "+" on income, "−" on expenses and no sign on transfers', async () => {
    setup()
    await ready()
    const amountOf = (concept: string) => within(screen.getAllByText(concept)[0].closest('tr') as HTMLElement).getAllByRole('cell')[6].textContent
    expect(amountOf('Cobro de FAC-900012')).toBe('+ RD$ 54,870.00')
    expect(amountOf('Compra equipos oficina')).toBe('− RD$ 21,450.00')
    expect(amountOf('Reposición de caja chica')).toBe('RD$ 5,000.00')
  })

  it('with the mock on it shows "Datos de prueba"', async () => {
    vi.stubEnv('VITE_MOCK_MOVEMENTS', 'true')
    setup()
    expect(await screen.findByText(MOCK_BADGE)).toBeTruthy()
  })

  it('the URL filters go to the API (the search as search)', async () => {
    const urls: URL[] = []
    setup('/movements?q=cobro&from=2026-12-01&to=2026-12-23&type=INCOME&origin=COLLECTION&method=CASH&category=CUSTOMER_PAYMENT&page=1')
    server.use(http.get(LIST_URL, ({ request }) => { urls.push(new URL(request.url)) }))
    await waitFor(() => expect(urls.length).toBeGreaterThan(0))
    expect(Object.fromEntries(urls[0].searchParams)).toEqual({
      search: 'cobro', from: '2026-12-01', to: '2026-12-23', type: 'INCOME', origin: 'COLLECTION', method: 'CASH',
      category: 'CUSTOMER_PAYMENT', page: '1', size: '20',
    })
  })

  it('changing each filter writes it to the URL and goes back to page 1', async () => {
    const { router, user } = setup()
    const urls = captureRequests()
    const query = () => Object.fromEntries(new URLSearchParams(router.state.location.search))
    // The URL changes before the screen: without waiting for it to repaint, the next filter would start from the previous one.
    const resetToPage1 = async () => {
      await router.navigate('/movements?page=1')
      await waitFor(() => expect(['Tipo', 'Origen', 'Medio', 'Categoría'].map((l) => select(l).value)).toEqual(['', '', '', '']))
      await screen.findByText(`Mostrando ${MOVEMENTS_SEED - 20} movimientos`)
    }
    for (const [label, option, name, value] of [
      ['Tipo', 'Egreso', 'type', 'EXPENSE'], ['Origen', 'Manual', 'origin', 'MANUAL'],
      ['Medio', 'Transferencia bancaria', 'method', 'TRANSFER'], ['Categoría', 'Comisiones bancarias', 'category', 'BANK_FEES'],
    ]) {
      await resetToPage1()
      await waitFor(() => expect(optionsOf(select(label))).toContain(option))
      await user.selectOptions(select(label), option)
      await waitFor(() => expect(query()).toEqual({ [name]: value }))
      await waitFor(() => expect(urls.at(-1)?.searchParams.get(name)).toBe(value))
      expect(urls.at(-1)?.searchParams.has('page')).toBe(false)
    }
    await resetToPage1()
    await user.type(screen.getByPlaceholderText('Buscar concepto o referencia'), 'comisión')
    await waitFor(() => expect(query()).toEqual({ q: 'comisión' }))
  })

  it('the categories come from the summary and all remain after choosing one', async () => {
    setup('/movements?category=MAINTENANCE')
    await ready()
    expect(select('Categoría').value).toBe('MAINTENANCE')
    expect(optionsOf(select('Categoría'))).toEqual([
      'Todas las categorías', 'Aportación de socios', 'Cobros de clientes', 'Comisiones bancarias', 'Equipos informáticos', 'Mantenimiento',
    ])
    expect(rows().every((r) => within(r).queryByText('Mantenimiento'))).toBe(true)
  })

  it('pagination', async () => {
    const { router, user } = setup()
    await ready()
    await user.click(screen.getByRole('button', { name: 'Siguiente' }))
    expect(await screen.findByText(`Mostrando ${MOVEMENTS_SEED - 20} movimientos`)).toBeTruthy()
    expect(router.state.location.search).toBe('?page=1')
  })

  it('empty, and an inverted range warns without querying', async () => {
    const { user } = setup('/movements?q=no-existe')
    expect(await screen.findByText(EMPTY)).toBeTruthy()
    await showFlow(user)
    expect(screen.getAllByText(NO_CHART_DATA)).toHaveLength(2)
    cleanup()
    const urls: URL[] = []
    setup('/movements?from=2026-12-20&to=2026-12-01')
    server.use(http.get(LIST_URL, ({ request }) => { urls.push(new URL(request.url)) }))
    expect(await screen.findByText(/"Desde" debe ser anterior/)).toBeTruthy()
    expect(urls).toEqual([])
  })

  it('error with retry', async () => {
    let failing = true
    const { user } = setup()
    server.use(http.get(LIST_URL, () => (failing ? fail(503) : undefined)))
    const retry = await screen.findByRole('button', { name: 'Reintentar' })
    failing = false
    await user.click(retry)
    expect(await ready()).toBeTruthy()
  })
})

describe('indicators and charts', () => {
  it('the button toggles between list and cash flow, changes its text and keeps the filters', async () => {
    const { router, user } = setup('/movements?type=EXPENSE')
    await ready()
    expect(screen.queryByRole('heading', { name: FLOW_TITLE })).toBeNull()

    await showFlow(user)
    expect(router.state.location.search).toBe('?type=EXPENSE&view=flow')
    expect(await screen.findByRole('heading', { name: FLOW_TITLE })).toBeTruthy()
    expect(screen.queryByRole('table')).toBeNull()
    expect(screen.queryByRole('button', { name: FLOW_TITLE })).toBeNull()
    expect(screen.queryByLabelText('Tipo')).toBeNull()
    expect(screen.queryByRole('searchbox')).toBeNull()
    expect(screen.getByText(FILTERED_NOTE, { exact: false })).toBeTruthy()

    await user.click(screen.getByRole('button', { name: 'Ingresos y egresos' }))
    expect(router.state.location.search).toBe('?type=EXPENSE')
    expect(await ready()).toBeTruthy()
    expect(select('Tipo').value).toBe('EXPENSE')
    expect(screen.queryByRole('heading', { name: FLOW_TITLE })).toBeNull()
  })

  it('the cash flow view also shows the error with retry', async () => {
    let failing = true
    const { user } = setup('/movements?view=flow')
    server.use(http.get(LIST_URL, () => (failing ? fail(503) : undefined)))
    const retry = await screen.findByRole('button', { name: 'Reintentar' })
    failing = false
    await user.click(retry)
    expect(await screen.findByRole('heading', { name: FLOW_TITLE })).toBeTruthy()
  })

  it("they are the server's summary, not a calculation over the rows", async () => {
    const { user } = setup()
    server.use(http.get(LIST_URL, () => ok(pageData())))
    await ready()
    await showFlow(user)
    expect(['Entradas', 'Salidas', 'Flujo neto', 'Saldo inicial', 'Saldo final', 'Movimientos'].map(card))
      .toEqual(['RD$ 9,999.99', 'RD$ 1,234.56', 'RD$ 8,765.43', 'RD$ 100.00', 'RD$ 8,865.43', '77'])
    const flow = screen.getByRole('group', { name: FLOW_TITLE })
    expect(within(flow).getByText('20/12/2026 · Ingreso: RD$ 400.00')).toBeTruthy()
    expect(within(flow).getByText('20/12/2026 · Egreso: RD$ 100.00')).toBeTruthy()
    expect([...flow.querySelectorAll<HTMLElement>('[data-tone]')].map((b) => [b.dataset.tone, b.style.width]))
      .toEqual([['income', '100%'], ['expense', '25%']])
    expect(within(screen.getByRole('group', { name: EXPENSES_TITLE })).getByText('Alquiler: RD$ 1,234.56')).toBeTruthy()
  })

  it('a null balance is shown as "Sin datos"', async () => {
    setup()
    server.use(http.get(LIST_URL, () => ok(pageData({ openingBalance: null, closingBalance: null }))))
    await ready()
    expect(card('Saldo inicial')).toBe('Sin datos')
    expect(card('Saldo final')).toBe('Sin datos')
  })

  it('internal transfers are listed, but neither add up nor appear in the charts', async () => {
    const { user } = setup('/movements?type=INTERNAL_TRANSFER')
    await ready()
    expect(rows()).toHaveLength(3)
    expect(['Entradas', 'Salidas', 'Flujo neto', 'Movimientos'].map(card)).toEqual(['RD$ 0.00', 'RD$ 0.00', 'RD$ 0.00', '3'])
    await showFlow(user)
    expect(screen.getAllByText(NO_CHART_DATA)).toHaveLength(2)
  })
})

describe('new movement', () => {
  const submit = () => within(dialog()).getByRole('button', { name: SUBMIT_LABEL })
  async function open(entry?: string) {
    const view = setup(entry)
    await ready()
    await view.user.click(screen.getByRole('button', { name: NEW_LABEL }))
    await within(dialog()).findByRole('option', { name: 'Caja general' })
    return view
  }
  /** Records the key and body of each POST; `reply` can answer instead of the mock. */
  function capturePosts(reply?: (attempt: number) => Response | undefined) {
    const posts: { key: string | null; body: unknown }[] = []
    server.use(http.post(LIST_URL, async ({ request }) => {
      posts.push({ key: request.headers.get('Idempotency-Key'), body: await request.clone().json() })
      return reply?.(posts.length) as undefined
    }))
    return posts
  }

  it('fields depending on the type', async () => {
    const { user } = await open()
    expect(within(dialog()).getByText(NEW_NOTE)).toBeTruthy()
    expect(field('Fecha*').value).toBe('2026-12-23')
    const categories = () => optionsOf(field('Categoría*') as unknown as HTMLSelectElement)
    expect(categories()).toEqual(MANUAL_CATEGORIES.INCOME.map((c) => categoryLabel(c)))
    expect(field('Cuenta de destino*')).toBeTruthy()
    expect(within(dialog()).queryByLabelText(/Cuenta de origen/)).toBeNull()

    await user.selectOptions(field('Tipo'), 'Egreso')
    expect(categories()).toEqual(MANUAL_CATEGORIES.EXPENSE.map((c) => categoryLabel(c)))
    expect(field('Cuenta de origen*')).toBeTruthy()
    expect(within(dialog()).queryByLabelText(/Cuenta de destino/)).toBeNull()

    await user.selectOptions(field('Tipo'), 'Transferencia interna')
    for (const hidden of [/Categoría/, /Medio de pago/, /Persona o entidad/]) expect(within(dialog()).queryByLabelText(hidden)).toBeNull()
    expect(field('Cuenta de origen*')).toBeTruthy()
    expect(field('Cuenta de destino*')).toBeTruthy()
    await user.type(field('Importe (RD$)*'), '5000')
    expect(within(dialog()).getByText('Importe: RD$ 5,000.00 · Sin efecto en el flujo neto')).toBeTruthy()
    expect(within(dialog()).queryByText(/Documento de soporte/)).toBeNull()
  })

  it('validations: does not send and warns in each field', async () => {
    const { user } = await open()
    const posts = capturePosts()
    await user.selectOptions(field('Medio de pago'), 'Cheque')
    await user.clear(field('Fecha*'))
    await user.type(field('Fecha*'), '2026-12-24')
    await user.click(submit())
    expect(await within(dialog()).findByText(REFERENCE_REQUIRED)).toBeTruthy()
    expect(within(dialog()).getByText(DATE_IN_FUTURE)).toBeTruthy()
    for (const label of ['Concepto*', 'Cuenta de destino*', 'Importe (RD$)*']) expect(field(label).getAttribute('aria-invalid')).toBe('true')

    await user.selectOptions(field('Tipo'), 'Transferencia interna')
    await user.selectOptions(field('Cuenta de origen*'), 'Caja general')
    await user.selectOptions(field('Cuenta de destino*'), 'Caja general')
    await user.click(submit())
    expect(await within(dialog()).findByText(SAME_ACCOUNT)).toBeTruthy()
    expect(posts).toEqual([])
  })

  it('income: exact body, a single submit, toast, close and reload of the list and the summary', async () => {
    const { user } = await open('/movements?category=OTHER_INCOME')
    expect(card('Entradas')).toBe('RD$ 0.00')
    const posts = capturePosts()
    await user.selectOptions(field('Categoría*'), 'Otros ingresos')
    await user.type(field('Concepto*'), ' Venta de chatarra ')
    await user.selectOptions(field('Medio de pago'), 'Transferencia bancaria')
    await user.selectOptions(field('Cuenta de destino*'), 'Banreservas')
    await user.type(field(/^Referencia bancaria/), 'TRX-1')
    await user.type(field('Importe (RD$)*'), '1500.5')
    await user.dblClick(submit())
    expect(await screen.findByText(/^Movimiento MOV-\d{6} registrado$/)).toBeTruthy()
    expect(screen.queryByRole('dialog')).toBeNull()
    expect(posts.map((p) => p.body)).toEqual([{
      type: 'INCOME', date: '2026-12-23', category: 'OTHER_INCOME', concept: 'Venta de chatarra', method: 'TRANSFER',
      account: accountIdOf(1, 'BANRESERVAS'), party: null, reference: 'TRX-1', amount: '1500.50', notes: null,
    }])
    await waitFor(() => expect(card('Entradas')).toBe('RD$ 1,500.50'))
    expect(within(rows()[0]).getByText('Venta de chatarra')).toBeTruthy()
  })

  it('internal transfer: does not send category, payment method or person', async () => {
    const { user } = await open()
    const posts = capturePosts()
    await user.type(field('Persona o entidad'), 'Ana')
    await user.selectOptions(field('Tipo'), 'Transferencia interna')
    await user.type(field('Concepto*'), 'Fondo')
    await user.selectOptions(field('Cuenta de origen*'), 'Caja general')
    await user.selectOptions(field('Cuenta de destino*'), 'Caja chica')
    await user.type(field('Importe (RD$)*'), '100')
    await user.click(submit())
    await screen.findByText(/^Movimiento MOV-/)
    expect(posts[0].body).toEqual({
      type: 'INTERNAL_TRANSFER', date: '2026-12-23', concept: 'Fondo', account: accountIdOf(1, 'GENERAL_CASH'),
      destinationAccount: accountIdOf(1, 'PETTY_CASH'),
      reference: null, amount: '100.00', notes: null,
    })
  })

  async function fill(user: ReturnType<typeof userEvent.setup>) {
    await user.type(field('Concepto*'), 'Aporte')
    await user.selectOptions(field('Cuenta de destino*'), 'Caja general')
    await user.type(field('Importe (RD$)*'), '10')
  }

  it('504: locks the fields and "Reintentar" repeats with the same key, also if the retry gets a 503', async () => {
    const { user } = await open()
    const posts = capturePosts((n) => (n === 1 ? fail(504) : n === 2 ? fail(503) : undefined))
    await fill(user)
    await user.click(submit())
    expect(await within(dialog()).findByText(UNCERTAIN)).toBeTruthy()
    expect((submit() as HTMLButtonElement).disabled).toBe(true)
    expect(field('Concepto*').matches(':disabled')).toBe(true)
    await user.click(within(dialog()).getByRole('button', { name: 'Reintentar' }))
    await waitFor(() => expect(posts).toHaveLength(2))
    await waitFor(() => expect((within(dialog()).getByRole('button', { name: 'Reintentar' }) as HTMLButtonElement).disabled).toBe(false))
    await user.click(within(dialog()).getByRole('button', { name: 'Reintentar' }))
    expect(await screen.findByText(/^Movimiento MOV-/)).toBeTruthy()
    expect(posts).toHaveLength(3)
    expect(new Set(posts.map((p) => p.key)).size).toBe(1)
    expect(posts[2].body).toEqual(posts[0].body)
  })

  it('400: the error goes to its field and the corrected body carries another key', async () => {
    const { user } = await open()
    const posts = capturePosts((n) => (n === 1 ? fail(400, 'Error de validación', 'concept: Ya existe hoy; body: Revisa los datos') : undefined))
    await fill(user)
    await user.click(submit())
    expect(await within(dialog()).findByText('Ya existe hoy')).toBeTruthy()
    expect(field('Concepto*').getAttribute('aria-invalid')).toBe('true')
    expect(within(dialog()).getByText('Revisa los datos')).toBeTruthy()
    await user.type(field('Concepto*'), ' 2')
    await user.click(submit())
    await screen.findByText(/^Movimiento MOV-/)
    expect(posts[1].key).not.toBe(posts[0].key)
  })

  it('closing: directly without changes; with changes, warns before discarding', async () => {
    const { user } = await open()
    await user.click(within(dialog()).getByRole('button', { name: 'Cancelar' }))
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())

    await user.click(screen.getByRole('button', { name: NEW_LABEL }))
    await user.type(field('Concepto*'), 'Aporte')
    await user.keyboard('{Escape}')
    const warning = await screen.findByRole('dialog', { name: '¿Descartar los cambios?' })
    await user.click(within(warning).getByRole('button', { name: 'Seguir editando' }))
    expect(field('Concepto*').value).toBe('Aporte')
    await user.click(within(dialog()).getByRole('button', { name: 'Cerrar' }))
    await user.click(within(await screen.findByRole('dialog', { name: '¿Descartar los cambios?' })).getByRole('button', { name: 'Descartar' }))
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
  })
})

describe('money accounts', () => {
  async function open() {
    const view = setup()
    await ready()
    await view.user.click(screen.getByRole('button', { name: ACCOUNTS_LABEL }))
    await within(screen.getByRole('dialog', { name: ACCOUNTS_TITLE })).findByText('Banco Popular')
    return view
  }

  it('creates an account and rejects a repeated name', async () => {
    const { user } = await open()
    await user.click(within(dialog()).getByRole('button', { name: ADD_ACCOUNT }))
    await user.type(field('Nombre*'), 'banreservas')
    await user.click(within(dialog()).getByRole('button', { name: 'Guardar cuenta' }))
    expect(await within(dialog()).findByText(DUPLICATE_ACCOUNT)).toBeTruthy()
    await user.clear(field('Nombre*'))
    await user.type(field('Nombre*'), 'Banco BHD')
    await user.click(within(dialog()).getByRole('button', { name: 'Guardar cuenta' }))
    expect(await within(dialog()).findByText('Banco BHD')).toBeTruthy()
  })

  it('starting balance: goes from "Sin datos" to the balance of the account and of the indicators', async () => {
    const bodies: unknown[] = []
    const { user } = await open()
    server.use(http.put(apiUrl('/companies/1/money-accounts/:id/starting-balance'), async ({ request }) => {
      bodies.push(await request.clone().json())
      return undefined
    }))
    expect(screen.getByText(NO_STARTING_BALANCES)).toBeTruthy()
    expect(within(dialog()).getAllByText(NO_ACCOUNT_BALANCE)).toHaveLength(5)
    await user.click(within(dialog()).getByRole('button', { name: 'Saldo de partida de Caja chica' }))
    await user.click(within(dialog()).getByRole('button', { name: 'Guardar saldo' }))
    expect(await within(dialog()).findByText('Es obligatorio')).toBeTruthy()
    await user.type(field(/^Saldo/), '1000')
    fireEvent.change(field(/^Fecha/), { target: { value: '2999-01-01' } })
    await user.click(within(dialog()).getByRole('button', { name: 'Guardar saldo' }))
    expect(await within(dialog()).findByText('No puede ser posterior a hoy')).toBeTruthy()
    expect(bodies).toHaveLength(0)
    fireEvent.change(field(/^Fecha/), { target: { value: '2026-01-01' } })
    await user.click(within(dialog()).getByRole('button', { name: 'Guardar saldo' }))

    // Three petty cash replenishments in the mock's data: 5,000.00 + 5,125.75 + 5,251.50.
    expect(await within(dialog()).findByText('Saldo: RD$ 16,377.25')).toBeTruthy()
    expect(bodies).toStrictEqual([{ amount: '1000.00', date: '2026-01-01' }])
    await waitFor(() => expect([card('Saldo inicial'), card('Saldo final')]).toEqual(['RD$ 1,000.00', 'RD$ 16,377.25']))
    expect(await screen.findByText(/^Los saldos no incluyen: Banco Popular, Banreservas, Caja general, Tarjetas por liquidar/)).toBeTruthy()
    expect(screen.queryByText(ONLY_DATES)).toBeNull()
    // Correcting it starts from the stored value.
    await user.click(within(dialog()).getByRole('button', { name: 'Saldo de partida de Caja chica' }))
    expect(field(/^Fecha/).value).toBe('2026-01-01')
    await user.click(within(dialog()).getByRole('button', { name: 'Volver' }))
    await user.click(within(dialog()).getByRole('button', { name: 'Cerrar' }))
    await user.selectOptions(select('Tipo'), 'Egreso')
    expect(await screen.findByText(ONLY_DATES)).toBeTruthy()
    expect(card('Saldo final')).toBe('RD$ 16,377.25')
    fireEvent.change(screen.getByLabelText('Hasta'), { target: { value: '2025-12-31' } })
    expect(await screen.findByText(BEFORE_BALANCES)).toBeTruthy()
    await waitFor(() => expect(card('Saldo final')).toBe('Sin datos'))
  })

  it('a deactivated account is no longer offered in new movements', async () => {
    const { user } = await open()
    await user.click(within(dialog()).getByRole('button', { name: 'Editar Banco Popular' }))
    await user.click(field('Activa'))
    await user.click(within(dialog()).getByRole('button', { name: 'Guardar cuenta' }))
    expect(await within(dialog()).findByText(/Inactiva/)).toBeTruthy()
    await user.click(within(dialog()).getByRole('button', { name: 'Cerrar' }))
    await user.click(screen.getByRole('button', { name: NEW_LABEL }))
    await within(dialog()).findByRole('option', { name: 'Banreservas' })
    expect(within(dialog()).queryByRole('option', { name: 'Banco Popular' })).toBeNull()
  })
})

describe('detail', () => {
  // Position in the list, the same as in the mock (0 = the most recent).
  const COLLECTION = 0
  const PAYMENT = 1
  const MANUAL = 2
  const TRANSFER = 3
  async function open(index: number, permissions = ACCOUNTANT) {
    const view = setup('/movements', { permissions })
    await ready()
    await view.user.click(within(rows()[index]).getByRole('button', { name: 'Ver detalle' }))
    await within(dialog()).findByText('Registrado por')
    return view
  }
  const dd = (label: string) => within(dialog()).getByText(label, { selector: 'dt' }).nextElementSibling?.textContent
  const originLink = () => within(dialog()).queryByRole('link', { name: OPEN_ORIGIN })

  it('on top, signed amount, concept, number and date; below, the other data, with "—" where empty', async () => {
    await open(COLLECTION)
    expect([...dialog().querySelectorAll('dt')].map((dt) => dt.textContent)).toEqual([
      'Categoría', 'Origen', 'Medio', 'Cuenta', 'Entidad', 'Comprobante', 'Observaciones', 'Registrado por',
    ])
    const row = rows()[COLLECTION].querySelectorAll('td')
    const [number, date, concept] = [...row].map((td) => td.textContent)
    expect(within(dialog()).getByText('+ RD$ 54,870.00')).toBeTruthy()
    expect(within(dialog()).getByText('Ingreso')).toBeTruthy()
    expect(within(dialog()).getByText(concept)).toBeTruthy()
    expect(within(dialog()).getByText(`${number} · ${date}`)).toBeTruthy()
    expect(dd('Origen')).toBe('Cobros de clientes')
    expect(dd('Cuenta')).toBe(NO_ACCOUNT)
    expect(dd('Observaciones')).toBe('—')
  })

  it('"Consultar origen": collection → receivable; payment → payable', async () => {
    await open(COLLECTION)
    expect(originLink()?.getAttribute('href')).toBe(`/receivables/${sourceIdOf(1, COLLECTION)}`)
    cleanup()
    await open(PAYMENT)
    expect(originLink()?.getAttribute('href')).toBe(`/payables/${sourceIdOf(1, PAYMENT)}`)
  })

  it.each([
    ['CASH_SALE', 'INCOME', 'Ventas de contado', '/invoices', 'INVOICES_READ'],
    ['CREDIT_NOTE_REFUND', 'EXPENSE', 'Notas de crédito', '/invoices', 'INVOICES_READ'],
    ['SUPPLIER_NOTE', 'INCOME', 'Notas de proveedores', '/purchases', 'PURCHASES_READ'],
    ['CASH_PURCHASE', 'EXPENSE', 'Compras de contado', '/purchases', 'PURCHASES_READ'],
  ] as const)('old %s: without payment method, account or author, with a link to its document', async (origin, type, label, path, permission) => {
    vi.stubEnv('VITE_FEATURE_INVOICES', 'true')
    vi.stubEnv('VITE_FEATURE_PURCHASES', 'true')
    const sourceId = sourceIdOf(1, 0)
    const page = pageData()
    const item = { ...page.items[0], origin, type, method: null }
    const { user } = setup('/movements', { permissions: [...ACCOUNTANT, permission] })
    server.use(
      http.get(LIST_URL, () => ok({ ...page, items: [item] })),
      http.get(`${LIST_URL}/:id`, () => ok({
        ...item, account: null, destinationAccount: null, party: null, reference: null, notes: null, sourceId, createdBy: null,
        createdAt: '2026-12-23T15:00:00.000Z',
      })),
    )
    await screen.findByText('REC-900024')
    expect(within(rows()[0]).getByText('No especificado')).toBeTruthy()
    await user.click(within(rows()[0]).getByRole('button', { name: 'Ver detalle' }))
    await within(dialog()).findByText('Registrado por')
    expect(dd('Origen')).toBe(label)
    expect(dd('Medio')).toBe('No especificado')
    expect(dd('Cuenta')).toBe(NO_ACCOUNT)
    expect(dd('Registrado por')).not.toContain('null')
    expect(originLink()?.getAttribute('href')).toBe(`${path}/${sourceId}`)
  })

  it('hidden on Manual and without access to the origin module', async () => {
    await open(MANUAL)
    expect(dd('Cuenta')).toBe('Banco Popular')
    expect(originLink()).toBeNull()
    cleanup()
    await open(TRANSFER)
    expect(dd('Destino')).toBe('Caja chica')
    expect(within(dialog()).queryByText('Categoría', { selector: 'dt' })).toBeNull()
    expect(originLink()).toBeNull()
    cleanup()
    await open(COLLECTION, ['FINANCE_READ', 'PAYABLES_READ'])
    expect(originLink()).toBeNull()
  })

  it('with the mock on, disabled: that origin does not exist in its module', async () => {
    vi.stubEnv('VITE_MOCK_MOVEMENTS', 'true')
    await open(COLLECTION)
    const button = within(dialog()).getByRole('button', { name: OPEN_ORIGIN }) as HTMLButtonElement
    expect(button.disabled).toBe(true)
    expect(button.title).toBe(MOCK_ORIGIN_HINT)
  })

  it('"Imprimir" marks only the detail', async () => {
    const { user } = await open(COLLECTION)
    const printed: (Element | null)[] = []
    vi.spyOn(window, 'print').mockImplementation(() => { printed.push(document.querySelector('[data-printing]')) })
    await user.click(within(dialog()).getByRole('button', { name: 'Imprimir' }))
    expect(printed).toEqual([dialog()])
  })

  it('error with retry', async () => {
    let failing = true
    const { user } = setup()
    server.use(http.get(`${LIST_URL}/:id`, () => (failing ? fail(503) : undefined)))
    await ready()
    await user.click(within(rows()[0]).getByRole('button', { name: 'Ver detalle' }))
    const retry = await within(dialog()).findByRole('button', { name: 'Reintentar' })
    failing = false
    await user.click(retry)
    expect(await within(dialog()).findByText('Registrado por')).toBeTruthy()
  })
})

function spyDownload() {
  const blobs: Blob[] = []
  const names: string[] = []
  Object.assign(URL, { createObjectURL: vi.fn((b: Blob) => { blobs.push(b); return 'blob:x' }), revokeObjectURL: vi.fn() })
  vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function click(this: HTMLAnchorElement) { names.push(this.download) })
  return { blobs, names }
}

describe('void and attachment', () => {
  const MANUAL = 2
  async function open(index = MANUAL, permissions = ACCOUNTANT) {
    const view = setup('/movements', { permissions })
    await ready()
    await view.user.click(within(rows()[index]).getByRole('button', { name: 'Ver detalle' }))
    await within(dialog()).findByText('Registrado por')
    return view
  }
  const button = (name: string) => within(dialog()).queryByRole('button', { name }) as HTMLButtonElement | null
  // jsdom's `File` cannot be sent with Node's `fetch`.
  const PDF = new NodeFile(['%PDF-1.7 prueba'], 'recibo ñ.pdf', { type: 'application/pdf' }) as File

  async function confirmVoid(user: ReturnType<typeof userEvent.setup>, reason = 'Importe equivocado') {
    await user.click(button(VOID_LABEL) as HTMLButtonElement)
    if (reason) await user.type(field(/^Motivo/), reason)
    await user.click(button('Anular movimiento') as HTMLButtonElement)
  }

  it('voiding asks for the reason; it stays marked in the list and out of the totals', async () => {
    const { user } = await open()
    const income = card('Entradas')
    await confirmVoid(user, '')
    expect(field(/^Motivo/).getAttribute('aria-invalid')).toBe('true')
    await user.type(field(/^Motivo/), 'Importe equivocado')
    await user.click(button('Anular movimiento') as HTMLButtonElement)
    expect(await within(dialog()).findByText('Movimiento anulado')).toBeTruthy()
    expect(within(dialog()).getByText('Importe equivocado')).toBeTruthy()
    expect(button(VOID_LABEL)).toBeNull()
    expect(button(ATTACH)).toBeNull()
    expect(within(rows()[MANUAL]).getByText(VOIDED)).toBeTruthy()
    await waitFor(() => expect(card('Entradas')).not.toBe(income))
    expect(card('Movimientos')).toBe(String(MOVEMENTS_SEED))
  })

  it.each([[409, ALREADY_VOIDED], [504, VOID_UNCERTAIN]])('a %d goes back to the refetched detail, with a notice', async (status, notice) => {
    const { user } = await open()
    let reads = 0
    server.use(
      http.post(`${LIST_URL}/:id/void`, () => fail(status)),
      http.get(`${LIST_URL}/:id`, () => { reads += 1 }),
    )
    await confirmVoid(user)
    expect(await within(dialog()).findByText(notice)).toBeTruthy()
    await waitFor(() => expect(reads).toBe(1))
  })

  it('attaches, downloads under its name and allows replacing', async () => {
    const { blobs, names } = spyDownload()
    const { user } = await open()
    expect(within(dialog()).getByText(NO_SUPPORT)).toBeTruthy()
    expect(button('Descargar')).toBeNull()
    await user.upload(field(FILE_LABEL), PDF)
    expect(await within(dialog()).findByText('recibo ñ.pdf')).toBeTruthy()
    expect(button(REPLACE)).toBeTruthy()
    await user.click(button('Descargar') as HTMLButtonElement)
    await waitFor(() => expect(names).toEqual(['recibo ñ.pdf']))
    expect(await blobs[0].text()).toBe('%PDF-1.7 prueba')
  })

  it('cancelling the file choice does not close the detail; Escape does', async () => {
    await open()
    // What the browser emits when the picker is canceled: it bubbles from the field up to the dialog.
    fireEvent(field(FILE_LABEL), new Event('cancel', { bubbles: true }))
    expect(within(dialog()).getByText(NO_SUPPORT)).toBeTruthy()
    fireEvent(dialog(), new Event('cancel', { cancelable: true }))
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
  })

  it("does not send a disallowed file and shows the server's reason without the field", async () => {
    const { user } = await open()
    let sent = 0
    server.use(http.put(`${LIST_URL}/:id/support`, () => { sent += 1; return fail(400, 'Error de validación', 'content: No es un PDF') }))
    await userEvent.setup({ applyAccept: false }).upload(field(FILE_LABEL), new File(['x'], 'a.html', { type: 'text/html' }))
    expect(await within(dialog()).findByText('El soporte debe ser un PDF, PNG o JPEG.')).toBeTruthy()
    expect(sent).toBe(0)
    await user.upload(field(FILE_LABEL), PDF)
    expect(await within(dialog()).findByText('No es un PDF')).toBeTruthy()
  })

  it('only on manual ones and with FINANCE_MANAGE', async () => {
    await open(0)
    expect(button(VOID_LABEL)).toBeNull()
    expect(within(dialog()).queryByText(NO_SUPPORT)).toBeNull()
    cleanup()
    await open(MANUAL, VIEWER)
    expect(within(dialog()).getByText(NO_SUPPORT)).toBeTruthy()
    expect(button(VOID_LABEL)).toBeNull()
    expect(button(ATTACH)).toBeNull()
  })
})

describe('export CSV', () => {
  it('downloads to movimientos.csv what the server builds with the filter, without the page', async () => {
    const { blobs, names } = spyDownload()
    const { user } = setup('/movements?origin=COLLECTION&page=1', { extra: 400 })
    await ready()
    const urls: URL[] = []
    server.use(http.get(`${LIST_URL}/export`, ({ request }) => { urls.push(new URL(request.url)) }))
    await user.click(screen.getByRole('button', { name: EXPORT_LABEL }))
    await waitFor(() => expect(names).toEqual([CSV_FILE]))
    expect(urls.map((u) => u.search)).toEqual(['?origin=COLLECTION&language=es-DO'])
    // 424 movements, 3 out of every 8 are collections: 159.
    const lines = (await blobs[0].text()).split('\r\n')
    expect(lines).toHaveLength(160)
    expect(lines.slice(1).every((l) => l.includes('"Ingreso";"Cobros de clientes"'))).toBe(true)
  })

  it('above the limit it warns and does not download', async () => {
    const { names } = spyDownload()
    const { user } = setup('/movements', { extra: 5000 })
    await ready()
    await user.click(screen.getByRole('button', { name: EXPORT_LABEL }))
    expect(await screen.findByText(tooManyRowsMessage(5000 + MOVEMENTS_SEED, 'movimientos'))).toBeTruthy()
    expect(names).toEqual([])
  })
})

describe('access', () => {
  it('ACCOUNTANT: menu, "Nuevo movimiento" and "Exportar CSV"', async () => {
    setup()
    await ready()
    expect(screen.getByRole('link', { name: 'Ingresos y egresos' }).getAttribute('href')).toBe('/movements')
    expect(screen.getByRole('button', { name: NEW_LABEL })).toBeTruthy()
    expect(screen.getByRole('button', { name: EXPORT_LABEL })).toBeTruthy()
  })

  it('VIEWER: views and opens the detail, but neither registers nor exports', async () => {
    setup('/movements', { permissions: VIEWER })
    await ready()
    expect(screen.getAllByRole('button', { name: 'Ver detalle' }).length).toBe(20)
    expect(screen.queryByRole('button', { name: NEW_LABEL })).toBeNull()
    expect(screen.queryByRole('button', { name: ACCOUNTS_LABEL })).toBeNull()
    expect(screen.queryByRole('button', { name: EXPORT_LABEL })).toBeNull()
  })

  it('without FINANCE_READ (even with the others): no menu and "Sin acceso"', async () => {
    setup('/movements', { permissions: ['FINANCE_MANAGE', 'REPORTS_EXPORT', 'RECEIVABLES_READ'] })
    expect(await screen.findByRole('heading', { name: /acceso/i })).toBeTruthy()
    expect(screen.queryByRole('link', { name: 'Ingresos y egresos' })).toBeNull()
  })

  it('with the flag off, the route does not exist and there is no menu', async () => {
    vi.stubEnv('VITE_FEATURE_MOVEMENTS', 'false')
    setup()
    expect(await screen.findByText(/no encontrada/i)).toBeTruthy()
    expect(screen.queryByRole('link', { name: 'Ingresos y egresos' })).toBeNull()
  })
})

describe('mock', () => {
  const headers = { Authorization: 'Bearer t', 'Content-Type': 'application/json' }
  const post = (companyId: number, body: unknown, key: string = crypto.randomUUID()) =>
    fetch(apiUrl(`/companies/${companyId}/movements`), { method: 'POST', headers: { ...headers, 'Idempotency-Key': key }, body: JSON.stringify(body) })
  const total = async (companyId: number) =>
    ((await (await fetch(apiUrl(`/companies/${companyId}/movements`), { headers })).json()) as { data: MovementsPageData }).data.totalElements
  const BODY = {
    type: 'EXPENSE', date: '2026-12-20', category: 'OTHER_EXPENSE', concept: 'Multa', method: 'CASH', account: accountIdOf(1, 'PETTY_CASH'),
    party: null, reference: null, amount: '10.00', notes: null,
  }

  it('separates companies, uses the injected date and the same key does not duplicate', async () => {
    server.use(...createMovementsHandlers({ latencyMs: 0, now: () => new Date('2026-12-20T15:00:00Z') }))
    const key = crypto.randomUUID()
    const first = (await (await post(1, BODY, key)).json()) as { data: MovementDetail }
    const again = (await (await post(1, BODY, key)).json()) as { data: MovementDetail }
    expect(again.data).toEqual(first.data)
    expect(await total(1)).toBe(MOVEMENTS_SEED + 1)
    expect(await total(2)).toBe(MOVEMENTS_SEED)
    expect((await post(1, { ...BODY, date: '2026-12-21' })).status).toBe(400)
  })

  it('rejects fields the type does not carry and unknown properties', async () => {
    server.use(...createMovementsHandlers({ latencyMs: 0 }))
    const detail = async (body: unknown) => ((await (await post(1, body)).json()) as { data: string }).data
    expect(await detail({ ...BODY, destinationAccount: accountIdOf(1, 'GENERAL_CASH') })).toContain('destinationAccount:')
    expect(await detail({ ...BODY, type: 'INTERNAL_TRANSFER', destinationAccount: accountIdOf(1, 'GENERAL_CASH') })).toContain('category:')
    expect(await detail({ ...BODY, status: 'X' })).toContain('status: campo no permitido')
  })
})
