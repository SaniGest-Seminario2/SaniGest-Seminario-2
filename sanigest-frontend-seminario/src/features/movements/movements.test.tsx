// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { File as NodeFile } from 'node:buffer'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { routes } from '@/app/router'
import { makeStore } from '@/app/store'
import { tokenReceived } from '@/features/auth/authSlice'
import { companySelected } from '@/features/company/activeCompanySlice'
import { REFERENCE_REQUIRED } from '@/features/shared-ledger/model/schemas'
import { accountIdOf, createMovementsHandlers, movementIdOf, MOVEMENTS_SEED, resetMovementsMock, sourceIdOf } from '@/mocks/movements'
import { DATE_IN_FUTURE } from '@/shared/forms/decimalFields'
import { tooManyRowsMessage } from '@/shared/lib/csv'
import { apiUrl, fail, ok, permissionsHandler, server } from '@/test/server'
import { CSV_FILE } from './api/movementsApi'
import {
  ALREADY_VOIDED, ATTACH, FILE_LABEL, MOCK_ORIGIN_HINT, NO_ACCOUNT, NO_SUPPORT, OPEN_ORIGIN, REPLACE, VOID_LABEL, VOID_UNCERTAIN,
} from './MovementDetailModal'
import { EXPENSES_TITLE, FILTERED_NOTE, FLOW_TITLE, NO_CHART_DATA } from './MovementsCharts'
import { ACCOUNTS_TITLE, ADD_ACCOUNT, DUPLICATE_ACCOUNT, NO_ACCOUNT_BALANCE } from './AccountsModal'
import { ACCOUNTS_LABEL, EMPTY, EXPORT_LABEL, MOCK_BADGE, NEW_LABEL } from './MovementsPage'
import { BEFORE_BALANCES, NO_STARTING_BALANCES, ONLY_DATES, VOIDED } from './model/format'
import { SAME_ACCOUNT } from './model/schemas'
import { MANUAL_CATEGORIES, type MovementDetail, type MovementsPageData } from './model/types'
import { NEW_NOTE, SUBMIT_LABEL, UNCERTAIN } from './NewMovementModal'

/** Ingresos y egresos sobre las rutas reales, con el menú y el mock. Hoy: miércoles 23/12/2026 en Santo Domingo. */

const NOW = new Date('2026-12-23T15:00:00Z')
const LIST_URL = apiUrl('/companies/1/movements')
const VIEWER = ['FINANCE_READ', 'RECEIVABLES_READ', 'PAYABLES_READ']
const ACCOUNTANT = [...VIEWER, 'FINANCE_MANAGE', 'REPORTS_EXPORT']

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => {
  // Solo `Date`: los temporizadores (debounce, MSW) siguen siendo reales.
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
      { companyId: 1, companyName: 'Empresa 1', membershipId: 'm-1', role: 'ACCOUNTANT', membershipStatus: 'ACTIVE', joinedAt: null },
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

/** Registra las URL pedidas al listado sin responder: el mock de `setup` sigue respondiendo. */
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
    id: movementIdOf(1, 0), number: 'REC-900024', date: '2026-12-23', concept: 'Cobro', category: 'Ventas', type: 'INCOME',
    origin: 'COLLECTION', method: 'CASH', amount: '1.00', voided: false,
  }],
  page: 0, size: 20, totalElements: 77, totalPages: 4,
  summary: {
    income: '9999.99', expense: '1234.56', net: '8765.43', openingBalance: '100.00', closingBalance: '8865.43',
    byDay: [{ day: '2026-12-20', income: '400.00', expense: '100.00' }], expensesByCategory: [{ category: 'Nómina', total: '1234.56' }],
    categories: ['Nómina', 'Ventas'], ...changes,
  },
})

describe('listado', () => {
  it('encabezado, columnas de la maqueta, conteo y sin aviso de prueba con el backend real', async () => {
    setup()
    expect(await screen.findByRole('heading', { name: 'Ingresos y egresos', level: 1 })).toBeTruthy()
    expect(screen.getByText('Consulta las entradas y salidas efectivas de dinero.')).toBeTruthy()
    expect(await screen.findByText('Mostrando 20 movimientos')).toBeTruthy()
    expect(screen.getAllByRole('columnheader').map((h) => h.textContent))
      .toEqual(['Referencia', 'Fecha', 'Concepto', 'Categoría', 'Origen', 'Medio', 'Importe', 'Acciones'])
    expect(card('Movimientos')).toBe(String(MOVEMENTS_SEED))
    expect(screen.queryByText(MOCK_BADGE)).toBeNull()
  })

  it('importe con "+" en ingresos, "−" en egresos y sin signo en transferencias', async () => {
    setup()
    await ready()
    const amountOf = (concept: string) => within(screen.getAllByText(concept)[0].closest('tr') as HTMLElement).getAllByRole('cell')[6].textContent
    expect(amountOf('Cobro de FAC-900012')).toBe('+ RD$ 54,870.00')
    expect(amountOf('Compra equipos oficina')).toBe('− RD$ 21,450.00')
    expect(amountOf('Reposición de caja chica')).toBe('RD$ 5,000.00')
  })

  it('con el mock activo avisa "Datos de prueba"', async () => {
    vi.stubEnv('VITE_MOCK_MOVEMENTS', 'true')
    setup()
    expect(await screen.findByText(MOCK_BADGE)).toBeTruthy()
  })

  it('los filtros de la URL van al API (búsqueda como search)', async () => {
    const urls: URL[] = []
    setup('/movements?q=cobro&from=2026-12-01&to=2026-12-23&type=INCOME&origin=COLLECTION&method=CASH&category=Cobros+de+clientes&page=1')
    server.use(http.get(LIST_URL, ({ request }) => { urls.push(new URL(request.url)) }))
    await waitFor(() => expect(urls.length).toBeGreaterThan(0))
    expect(Object.fromEntries(urls[0].searchParams)).toEqual({
      search: 'cobro', from: '2026-12-01', to: '2026-12-23', type: 'INCOME', origin: 'COLLECTION', method: 'CASH',
      category: 'Cobros de clientes', page: '1', size: '20',
    })
  })

  it('cambiar cada filtro lo escribe en la URL y vuelve a la página 1', async () => {
    const { router, user } = setup()
    const urls = captureRequests()
    const query = () => Object.fromEntries(new URLSearchParams(router.state.location.search))
    // La URL cambia antes que la pantalla: sin esperar a que se repinte, el filtro siguiente partiría de la anterior.
    const resetToPage1 = async () => {
      await router.navigate('/movements?page=1')
      await waitFor(() => expect(['Tipo', 'Origen', 'Medio', 'Categoría'].map((l) => select(l).value)).toEqual(['', '', '', '']))
      await screen.findByText(`Mostrando ${MOVEMENTS_SEED - 20} movimientos`)
    }
    for (const [label, option, name, value] of [
      ['Tipo', 'Egreso', 'type', 'EXPENSE'], ['Origen', 'Manual', 'origin', 'MANUAL'],
      ['Medio', 'Transferencia bancaria', 'method', 'TRANSFER'], ['Categoría', 'Comisiones bancarias', 'category', 'Comisiones bancarias'],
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

  it('las categorías salen del summary y siguen todas al elegir una', async () => {
    setup('/movements?category=Servicios')
    await ready()
    expect(select('Categoría').value).toBe('Servicios')
    expect(optionsOf(select('Categoría'))).toEqual([
      'Todas las categorías', 'Aportación de socios', 'Cobros de clientes', 'Comisiones bancarias', 'Servicios', 'Suministros',
    ])
    expect(rows().every((r) => within(r).queryByText('Servicios'))).toBe(true)
  })

  it('paginación', async () => {
    const { router, user } = setup()
    await ready()
    await user.click(screen.getByRole('button', { name: 'Siguiente' }))
    expect(await screen.findByText(`Mostrando ${MOVEMENTS_SEED - 20} movimientos`)).toBeTruthy()
    expect(router.state.location.search).toBe('?page=1')
  })

  it('vacío, y un rango invertido avisa sin consultar', async () => {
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

  it('error con reintento', async () => {
    let failing = true
    const { user } = setup()
    server.use(http.get(LIST_URL, () => (failing ? fail(503) : undefined)))
    const retry = await screen.findByRole('button', { name: 'Reintentar' })
    failing = false
    await user.click(retry)
    expect(await ready()).toBeTruthy()
  })
})

describe('indicadores y gráficos', () => {
  it('el botón alterna listado y flujo de efectivo, cambia de texto y conserva los filtros', async () => {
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

  it('la vista de flujo también muestra el error con reintento', async () => {
    let failing = true
    const { user } = setup('/movements?view=flow')
    server.use(http.get(LIST_URL, () => (failing ? fail(503) : undefined)))
    const retry = await screen.findByRole('button', { name: 'Reintentar' })
    failing = false
    await user.click(retry)
    expect(await screen.findByRole('heading', { name: FLOW_TITLE })).toBeTruthy()
  })

  it('son el summary del servidor, no un cálculo sobre las filas', async () => {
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
    expect(within(screen.getByRole('group', { name: EXPENSES_TITLE })).getByText('Nómina: RD$ 1,234.56')).toBeTruthy()
  })

  it('un saldo null se muestra como "Sin datos"', async () => {
    setup()
    server.use(http.get(LIST_URL, () => ok(pageData({ openingBalance: null, closingBalance: null }))))
    await ready()
    expect(card('Saldo inicial')).toBe('Sin datos')
    expect(card('Saldo final')).toBe('Sin datos')
  })

  it('las transferencias internas se listan, pero no suman ni aparecen en los gráficos', async () => {
    const { user } = setup('/movements?type=INTERNAL_TRANSFER')
    await ready()
    expect(rows()).toHaveLength(3)
    expect(['Entradas', 'Salidas', 'Flujo neto', 'Movimientos'].map(card)).toEqual(['RD$ 0.00', 'RD$ 0.00', 'RD$ 0.00', '3'])
    await showFlow(user)
    expect(screen.getAllByText(NO_CHART_DATA)).toHaveLength(2)
  })
})

describe('nuevo movimiento', () => {
  const submit = () => within(dialog()).getByRole('button', { name: SUBMIT_LABEL })
  async function open(entry?: string) {
    const view = setup(entry)
    await ready()
    await view.user.click(screen.getByRole('button', { name: NEW_LABEL }))
    await within(dialog()).findByRole('option', { name: 'Caja general' })
    return view
  }
  /** Registra clave y cuerpo de cada POST; `reply` puede responder en lugar del mock. */
  function capturePosts(reply?: (attempt: number) => Response | undefined) {
    const posts: { key: string | null; body: unknown }[] = []
    server.use(http.post(LIST_URL, async ({ request }) => {
      posts.push({ key: request.headers.get('Idempotency-Key'), body: await request.clone().json() })
      return reply?.(posts.length) as undefined
    }))
    return posts
  }

  it('campos según el tipo', async () => {
    const { user } = await open()
    expect(within(dialog()).getByText(NEW_NOTE)).toBeTruthy()
    expect(field('Fecha*').value).toBe('2026-12-23')
    const categories = () => optionsOf(field('Categoría*') as unknown as HTMLSelectElement)
    expect(categories()).toEqual(MANUAL_CATEGORIES.INCOME)
    expect(field('Cuenta de destino*')).toBeTruthy()
    expect(within(dialog()).queryByLabelText(/Cuenta de origen/)).toBeNull()

    await user.selectOptions(field('Tipo'), 'Egreso')
    expect(categories()).toEqual(MANUAL_CATEGORIES.EXPENSE)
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

  it('validaciones: no envía y avisa en cada campo', async () => {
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

  it('ingreso: cuerpo exacto, un solo envío, toast, cierre y recarga del listado y el summary', async () => {
    const { user } = await open('/movements?category=Otros+ingresos')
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
      type: 'INCOME', date: '2026-12-23', category: 'Otros ingresos', concept: 'Venta de chatarra', method: 'TRANSFER',
      account: accountIdOf(1, 'BANRESERVAS'), party: null, reference: 'TRX-1', amount: '1500.50', notes: null,
    }])
    await waitFor(() => expect(card('Entradas')).toBe('RD$ 1,500.50'))
    expect(within(rows()[0]).getByText('Venta de chatarra')).toBeTruthy()
  })

  it('transferencia interna: no envía categoría, medio ni persona', async () => {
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

  it('504: bloquea los campos y "Reintentar" repite con la misma clave, también si el reintento da 503', async () => {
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

  it('400: el error va a su campo y el cuerpo corregido lleva otra clave', async () => {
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

  it('cerrar: sin cambios, directo; con cambios, avisa antes de descartar', async () => {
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

describe('cuentas de dinero', () => {
  async function open() {
    const view = setup()
    await ready()
    await view.user.click(screen.getByRole('button', { name: ACCOUNTS_LABEL }))
    await within(screen.getByRole('dialog', { name: ACCOUNTS_TITLE })).findByText('Banco Popular')
    return view
  }

  it('crea una cuenta y rechaza un nombre repetido', async () => {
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

  it('saldo de partida: pasa de "Sin datos" al saldo de la cuenta y a los indicadores', async () => {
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

    // Tres reposiciones de caja chica en los datos del mock: 5,000.00 + 5,125.75 + 5,251.50.
    expect(await within(dialog()).findByText('Saldo: RD$ 16,377.25')).toBeTruthy()
    expect(bodies).toStrictEqual([{ amount: '1000.00', date: '2026-01-01' }])
    await waitFor(() => expect([card('Saldo inicial'), card('Saldo final')]).toEqual(['RD$ 1,000.00', 'RD$ 16,377.25']))
    expect(await screen.findByText(/^Los saldos no incluyen: Banco Popular, Banreservas, Caja general, Tarjetas por liquidar/)).toBeTruthy()
    expect(screen.queryByText(ONLY_DATES)).toBeNull()
    // Corregirlo parte del valor guardado.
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

  it('una cuenta desactivada deja de ofrecerse en los movimientos nuevos', async () => {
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

describe('detalle', () => {
  // Posición en el listado, la misma que en el mock (0 = el más reciente).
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

  it('arriba, importe con signo, concepto, número y fecha; debajo, los demás datos, con "—" en los vacíos', async () => {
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

  it('"Consultar origen": cobro → cuenta por cobrar; pago → cuenta por pagar', async () => {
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
  ] as const)('%s antigua: sin medio, cuenta ni autor, con enlace a su documento', async (origin, type, label, path, permission) => {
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

  it('oculto en Manual y sin acceso al módulo de origen', async () => {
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

  it('con el mock activo, deshabilitado: ese origen no existe en su módulo', async () => {
    vi.stubEnv('VITE_MOCK_MOVEMENTS', 'true')
    await open(COLLECTION)
    const button = within(dialog()).getByRole('button', { name: OPEN_ORIGIN }) as HTMLButtonElement
    expect(button.disabled).toBe(true)
    expect(button.title).toBe(MOCK_ORIGIN_HINT)
  })

  it('"Imprimir" marca solo la ficha', async () => {
    const { user } = await open(COLLECTION)
    const printed: (Element | null)[] = []
    vi.spyOn(window, 'print').mockImplementation(() => { printed.push(document.querySelector('[data-printing]')) })
    await user.click(within(dialog()).getByRole('button', { name: 'Imprimir' }))
    expect(printed).toEqual([dialog()])
  })

  it('error con reintento', async () => {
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

describe('anular y soporte', () => {
  const MANUAL = 2
  async function open(index = MANUAL, permissions = ACCOUNTANT) {
    const view = setup('/movements', { permissions })
    await ready()
    await view.user.click(within(rows()[index]).getByRole('button', { name: 'Ver detalle' }))
    await within(dialog()).findByText('Registrado por')
    return view
  }
  const button = (name: string) => within(dialog()).queryByRole('button', { name }) as HTMLButtonElement | null
  // El `File` de jsdom no se puede enviar con el `fetch` de Node.
  const PDF = new NodeFile(['%PDF-1.7 prueba'], 'recibo ñ.pdf', { type: 'application/pdf' }) as File

  async function confirmVoid(user: ReturnType<typeof userEvent.setup>, reason = 'Importe equivocado') {
    await user.click(button(VOID_LABEL) as HTMLButtonElement)
    if (reason) await user.type(field(/^Motivo/), reason)
    await user.click(button('Anular movimiento') as HTMLButtonElement)
  }

  it('anular pide el motivo; queda marcado en el listado y fuera de los totales', async () => {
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

  it.each([[409, ALREADY_VOIDED], [504, VOID_UNCERTAIN]])('un %d vuelve al detalle releído, con aviso', async (status, notice) => {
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

  it('adjunta, descarga con su nombre y permite reemplazar', async () => {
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

  it('cancelar la elección del archivo no cierra el detalle; Escape sí', async () => {
    await open()
    // Lo que emite el navegador al cancelar el selector: sube desde el campo hasta el diálogo.
    fireEvent(field(FILE_LABEL), new Event('cancel', { bubbles: true }))
    expect(within(dialog()).getByText(NO_SUPPORT)).toBeTruthy()
    fireEvent(dialog(), new Event('cancel', { cancelable: true }))
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
  })

  it('no envía un archivo no admitido y muestra el motivo del servidor sin el campo', async () => {
    const { user } = await open()
    let sent = 0
    server.use(http.put(`${LIST_URL}/:id/support`, () => { sent += 1; return fail(400, 'Error de validación', 'content: No es un PDF') }))
    await userEvent.setup({ applyAccept: false }).upload(field(FILE_LABEL), new File(['x'], 'a.html', { type: 'text/html' }))
    expect(await within(dialog()).findByText('El soporte debe ser un PDF, PNG o JPEG.')).toBeTruthy()
    expect(sent).toBe(0)
    await user.upload(field(FILE_LABEL), PDF)
    expect(await within(dialog()).findByText('No es un PDF')).toBeTruthy()
  })

  it('solo en los manuales y con FINANCE_MANAGE', async () => {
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

describe('exportar CSV', () => {
  it('descarga en movimientos.csv lo que arma el servidor con el filtro, sin la página', async () => {
    const { blobs, names } = spyDownload()
    const { user } = setup('/movements?origin=COLLECTION&page=1', { extra: 400 })
    await ready()
    const urls: URL[] = []
    server.use(http.get(`${LIST_URL}/export`, ({ request }) => { urls.push(new URL(request.url)) }))
    await user.click(screen.getByRole('button', { name: EXPORT_LABEL }))
    await waitFor(() => expect(names).toEqual([CSV_FILE]))
    expect(urls.map((u) => u.search)).toEqual(['?origin=COLLECTION'])
    // 424 movimientos, 3 de cada 8 son cobros: 159.
    const lines = (await blobs[0].text()).split('\r\n')
    expect(lines).toHaveLength(160)
    expect(lines.slice(1).every((l) => l.includes('"Ingreso";"Cobros de clientes"'))).toBe(true)
  })

  it('por encima del límite avisa y no descarga', async () => {
    const { names } = spyDownload()
    const { user } = setup('/movements', { extra: 5000 })
    await ready()
    await user.click(screen.getByRole('button', { name: EXPORT_LABEL }))
    expect(await screen.findByText(tooManyRowsMessage(5000 + MOVEMENTS_SEED, 'movimientos'))).toBeTruthy()
    expect(names).toEqual([])
  })
})

describe('acceso', () => {
  it('ACCOUNTANT: menú, "Nuevo movimiento" y "Exportar CSV"', async () => {
    setup()
    await ready()
    expect(screen.getByRole('link', { name: 'Ingresos y egresos' }).getAttribute('href')).toBe('/movements')
    expect(screen.getByRole('button', { name: NEW_LABEL })).toBeTruthy()
    expect(screen.getByRole('button', { name: EXPORT_LABEL })).toBeTruthy()
  })

  it('VIEWER: consulta y abre el detalle, pero no registra ni exporta', async () => {
    setup('/movements', { permissions: VIEWER })
    await ready()
    expect(screen.getAllByRole('button', { name: 'Ver detalle' }).length).toBe(20)
    expect(screen.queryByRole('button', { name: NEW_LABEL })).toBeNull()
    expect(screen.queryByRole('button', { name: ACCOUNTS_LABEL })).toBeNull()
    expect(screen.queryByRole('button', { name: EXPORT_LABEL })).toBeNull()
  })

  it('sin FINANCE_READ (aunque tenga los otros): sin menú y "Sin acceso"', async () => {
    setup('/movements', { permissions: ['FINANCE_MANAGE', 'REPORTS_EXPORT', 'RECEIVABLES_READ'] })
    expect(await screen.findByRole('heading', { name: /acceso/i })).toBeTruthy()
    expect(screen.queryByRole('link', { name: 'Ingresos y egresos' })).toBeNull()
  })

  it('con el flag apagado, la ruta no existe y no hay menú', async () => {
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
    type: 'EXPENSE', date: '2026-12-20', category: 'Otros egresos', concept: 'Multa', method: 'CASH', account: accountIdOf(1, 'PETTY_CASH'),
    party: null, reference: null, amount: '10.00', notes: null,
  }

  it('separa las empresas, usa la fecha inyectada y la misma clave no duplica', async () => {
    server.use(...createMovementsHandlers({ latencyMs: 0, now: () => new Date('2026-12-20T15:00:00Z') }))
    const key = crypto.randomUUID()
    const first = (await (await post(1, BODY, key)).json()) as { data: MovementDetail }
    const again = (await (await post(1, BODY, key)).json()) as { data: MovementDetail }
    expect(again.data).toEqual(first.data)
    expect(await total(1)).toBe(MOVEMENTS_SEED + 1)
    expect(await total(2)).toBe(MOVEMENTS_SEED)
    expect((await post(1, { ...BODY, date: '2026-12-21' })).status).toBe(400)
  })

  it('rechaza campos que el tipo no lleva y propiedades desconocidas', async () => {
    server.use(...createMovementsHandlers({ latencyMs: 0 }))
    const detail = async (body: unknown) => ((await (await post(1, body)).json()) as { data: string }).data
    expect(await detail({ ...BODY, destinationAccount: accountIdOf(1, 'GENERAL_CASH') })).toContain('destinationAccount:')
    expect(await detail({ ...BODY, type: 'INTERNAL_TRANSFER', destinationAccount: accountIdOf(1, 'GENERAL_CASH') })).toContain('category:')
    expect(await detail({ ...BODY, status: 'X' })).toContain('status: campo no permitido')
  })
})
