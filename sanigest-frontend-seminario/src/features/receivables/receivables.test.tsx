// @vitest-environment jsdom
import { cleanup, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { routes } from '@/app/router'
import { makeStore } from '@/app/store'
import { tokenReceived } from '@/features/auth/authSlice'
import { companySelected } from '@/features/company/activeCompanySlice'
import { createCustomersHandlers, resetCustomersMock } from '@/mocks/customers'
import { createReceivablesHandlers, resetReceivablesMock } from '@/mocks/receivables'
import { todayIso } from '@/shared/lib/businessDate'
import { apiUrl, fail, ok, permissionsHandler, server } from '@/test/server'
import { MOCK_LINK_HINT } from './InvoiceLink'
import { AMOUNT_OVER_BALANCE } from './model/schemas'
import { NO_PAYMENTS, NO_PAYMENTS_ACCESS } from './ReceivableDetailPage'
import { INCLUDE_PAID, MOCK_BADGE } from './ReceivablesListPage'
import { CHANGED, UNCERTAIN } from './RegisterPaymentModal'

/** Pantallas de cuentas por cobrar sobre las rutas reales, con el menú y los mocks de clientes y cuentas por cobrar. */

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => vi.stubEnv('VITE_FEATURE_RECEIVABLES', 'true'))
afterEach(() => {
  server.resetHandlers()
  resetReceivablesMock()
  resetCustomersMock()
  vi.unstubAllEnvs()
})
afterAll(() => server.close())

const CASHIER = ['RECEIVABLES_READ', 'PAYMENTS_READ', 'PAYMENTS_CREATE', 'INVOICES_READ', 'CUSTOMERS_READ']
const BILLER = ['RECEIVABLES_READ', 'PAYMENTS_READ', 'INVOICES_READ', 'INVOICES_CREATE', 'CUSTOMERS_READ', 'PRODUCTS_READ']
const ACCOUNTANT = ['RECEIVABLES_READ', 'RECEIVABLES_MANAGE', 'PAYMENTS_READ', 'INVOICES_READ', 'CUSTOMERS_READ']
const idOf = (i: number) => `00000000-0000-4000-d000-0001${String(i).padStart(8, '0')}`
/** FAC-900001: Sarai Rodríguez, RD$ 18,500.00 pendientes, vence en 20 días. */
const FIRST = idOf(0)
/** FAC-900003: Ana Pérez 1, parcial, vence hoy. */
const PARTIAL = idOf(2)
const PAYMENTS_URL = apiUrl(`/companies/1/invoices/${FIRST}/payments`)

function setup(entry: string, { permissions = CASHIER } = {}) {
  server.use(
    permissionsHandler({ 1: permissions }),
    http.get(apiUrl('/users/me'), () => ok({ id: 'u1', firstName: 'Ana', lastName: 'Pérez', email: 'ana@example.com' })),
    http.get(apiUrl('/users/me/companies'), () => ok([
      { companyId: 1, companyName: 'Empresa 1', membershipId: 'm-1', role: 'CASHIER', membershipStatus: 'ACTIVE', joinedAt: null },
    ])),
    ...createReceivablesHandlers({ latencyMs: 0 }),
    ...createCustomersHandlers({ latencyMs: 0 }),
  )
  const store = makeStore()
  store.dispatch(tokenReceived('t'))
  store.dispatch(companySelected(1))
  const router = createMemoryRouter(routes[0].children ?? [], { initialEntries: [entry] })
  render(<Provider store={store}><RouterProvider router={router} /></Provider>)
  return { router, user: userEvent.setup() }
}

/** Otra sesión registra un cobro directamente en la API. */
async function payElsewhere(invoiceId: string, amount: string) {
  const headers = { Authorization: 'Bearer otro', 'Content-Type': 'application/json' }
  const d = await (await fetch(apiUrl(`/companies/1/receivables/${invoiceId}`), { headers })).json() as { data: { invoiceVersion: number } }
  const response = await fetch(apiUrl(`/companies/1/invoices/${invoiceId}/payments`), {
    method: 'POST', headers: { ...headers, 'Idempotency-Key': crypto.randomUUID() },
    body: JSON.stringify({ amount, paymentDate: todayIso(), method: 'CASH', invoiceVersion: d.data.invoiceVersion }),
  })
  expect(response.status).toBe(201)
}

const select = (label: string) => screen.getByLabelText(label) as HTMLSelectElement
const optionsOf = (element: HTMLSelectElement) => [...element.options].map((o) => o.text)
const indicator = (label: string) => screen.getByText(label, { selector: 'small' }).nextElementSibling?.textContent
const search = (router: ReturnType<typeof setup>['router']) => new URLSearchParams(router.state.location.search)
const dialog = () => screen.getByRole('dialog', { name: 'Registrar cobro' })

describe('listado', () => {
  it('encabezado, menú, indicadores, filtros y columnas de la maqueta, sin "Sin conexión al backend"', async () => {
    setup('/receivables')
    await screen.findByRole('table')
    expect(screen.getByRole('heading', { level: 1, name: 'Cuentas por cobrar' })).toBeTruthy()
    expect(screen.getByText('Consulta la información de cuentas por cobrar.')).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Cuentas por cobrar' }).getAttribute('href')).toBe('/receivables')
    expect(screen.getByPlaceholderText('Buscar cliente, factura o NCF')).toBeTruthy()
    expect(optionsOf(select('Estado'))).toEqual(['Todos', 'Pendiente', 'Parcial', 'Vencida', 'Pagada'])
    expect(optionsOf(select('Antigüedad'))).toEqual(['Toda la antigüedad', 'Por vencer', '1–30 días', '31–60 días', '61–90 días', '+90 días'])
    expect(screen.getByLabelText('Cliente')).toBeTruthy()
    expect(screen.queryByLabelText('Filtrar registros')).toBeNull()
    expect(screen.getAllByRole('columnheader').map((th) => th.textContent))
      .toEqual(['Cliente', 'Documento', 'Vencimiento', 'Monto original', 'Saldo', 'Estado', 'Acciones'])
    expect(await screen.findByText('Mostrando 13 de 13 registros')).toBeTruthy()
    for (const label of ['Saldo pendiente', 'Vencido', 'Por vencer', '1–30 días', '31–60 días', '61–90 días', '+90 días', 'Cobrado en el período']) {
      expect(indicator(label)).toMatch(/^RD\$ /)
    }
    expect(screen.getByText('Vencido', { selector: 'small' }).nextElementSibling?.className).toMatch(/danger/)
    expect(screen.queryByText('Sin conexión al backend')).toBeNull()
    expect(screen.queryByText(MOCK_BADGE)).toBeNull()
  })

  it('una fila vencida dice "vencida hace N días" en rojo, con NCF bajo el número', async () => {
    setup('/receivables')
    const row = (await screen.findByText('FAC-900011')).closest('tr') as HTMLElement
    expect(within(row).getByText('B0100090011')).toBeTruthy()
    expect(within(row).getByText(/^vencida hace 130 días$/)).toBeTruthy()
    expect(within(row).getByText('Vencida')).toBeTruthy()
  })

  it('filtros en la URL: estado, clic en un tramo (y otro clic lo quita) e "Incluir pagadas"', async () => {
    const { router, user } = setup('/receivables')
    await screen.findByText('Mostrando 13 de 13 registros')
    await user.selectOptions(select('Estado'), 'Vencida')
    expect(search(router).get('status')).toBe('OVERDUE')
    expect((screen.getByLabelText(INCLUDE_PAID) as HTMLInputElement).disabled).toBe(true)
    await user.selectOptions(select('Estado'), 'Todos')

    const tramo = screen.getByRole('button', { name: /31–60 días/ })
    await user.click(tramo)
    expect(search(router).get('aging')).toBe('D31_60')
    expect(tramo.getAttribute('aria-pressed')).toBe('true')
    expect(select('Antigüedad').value).toBe('D31_60')
    expect(await screen.findByText('Mostrando 2 de 2 registros')).toBeTruthy()
    await user.click(tramo)
    expect(search(router).get('aging')).toBeNull()

    await user.click(screen.getByLabelText(INCLUDE_PAID))
    expect(search(router).get('includePaid')).toBe('true')
    expect(await screen.findByText('Mostrando 15 de 15 registros')).toBeTruthy()
  })

  it('al abrir con filtros en la URL, los aplica (cliente incluido)', async () => {
    setup('/receivables?customerId=00000000-0000-4000-9000-000100000000&status=PENDING')
    expect(await screen.findByText('Mostrando 2 de 2 registros')).toBeTruthy()
    expect(screen.getAllByRole('row').slice(1).every((tr) => within(tr).queryByText('Sarai Rodríguez'))).toBe(true)
    expect(select('Estado').value).toBe('PENDING')
  })

  it('"Ver detalle" lleva a la ficha', async () => {
    const { router, user } = setup('/receivables')
    const row = (await screen.findByText('FAC-900001')).closest('tr') as HTMLElement
    await user.click(within(row).getByRole('link', { name: 'Ver detalle' }))
    expect(router.state.location.pathname).toBe(`/receivables/${FIRST}`)
    expect(await screen.findByRole('heading', { name: 'FAC-900001 · Sarai Rodríguez' })).toBeTruthy()
  })
})

describe('ficha', () => {
  it('indicadores, datos, historial y enlace a la factura (con backend real)', async () => {
    setup(`/receivables/${PARTIAL}`)
    await screen.findByRole('heading', { name: 'FAC-900003 · Ana Pérez 1' })
    expect(indicator('Total')).toBe('RD$ 11,505.00')
    expect(indicator('Cobrado')).toBe('RD$ 3,835.00')
    expect(indicator('Saldo')).toBe('RD$ 7,670.00')
    expect(screen.getByText('Parcial')).toBeTruthy()
    expect(screen.getByText('Días de atraso', { selector: 'dt' }).nextElementSibling?.textContent).toBe('0')
    expect(screen.getByRole('link', { name: 'Ver factura' }).getAttribute('href')).toBe(`/invoices/${PARTIAL}`)
    const history = screen.getByRole('region', { name: 'Historial de cobros' })
    expect(within(history).getAllByRole('columnheader').map((th) => th.textContent))
      .toEqual(['Recibo', 'Fecha', 'Método', 'Referencia', 'Monto', 'Registrado por'])
    expect(within(history).getByText('REC-000001')).toBeTruthy()
    expect(within(history).getByText('Transferencia')).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Volver al listado' }).getAttribute('href')).toBe('/receivables')
  })

  it('sin cobros: "Aún no hay cobros registrados"', async () => {
    setup(`/receivables/${FIRST}`)
    expect(await screen.findByText(NO_PAYMENTS)).toBeTruthy()
  })
})

describe('mock autónomo', () => {
  it('marca "Datos de prueba" y deshabilita los enlaces a las facturas', async () => {
    vi.stubEnv('VITE_MOCK_RECEIVABLES', 'true')
    const { user } = setup('/receivables')
    const number = await screen.findByText('FAC-900001')
    expect(screen.getByText(MOCK_BADGE)).toBeTruthy()
    expect(number.tagName).toBe('SPAN')
    expect(number.getAttribute('aria-disabled')).toBe('true')
    expect(number.getAttribute('title')).toBe(MOCK_LINK_HINT)
    expect(screen.queryAllByRole('link').some((a) => a.getAttribute('href')?.startsWith('/invoices/'))).toBe(false)
    await user.click(within(number.closest('tr') as HTMLElement).getByRole('link', { name: 'Ver detalle' }))
    const viewInvoice = await screen.findByRole('button', { name: 'Ver factura' }) as HTMLButtonElement
    expect(viewInvoice.disabled).toBe(true)
  })

  it('con el backend real, el número enlaza a la factura', async () => {
    setup('/receivables')
    expect((await screen.findByRole('link', { name: 'FAC-900001' })).getAttribute('href')).toBe(`/invoices/${FIRST}`)
  })
})

describe('registrar cobro', () => {
  async function openFromDetail(user: ReturnType<typeof userEvent.setup>) {
    await screen.findByRole('heading', { name: 'FAC-900001 · Sarai Rodríguez' })
    const opener = screen.getByRole('button', { name: 'Registrar cobro' })
    await user.click(opener)
    await within(dialog()).findByLabelText(/^Monto/)
    return opener
  }
  const amount = () => within(dialog()).getByLabelText(/^Monto/) as HTMLInputElement
  const submit = () => within(dialog()).getByRole('button', { name: 'Registrar cobro' }) as HTMLButtonElement

  it('por defecto el saldo completo y hoy; muestra el saldo después y bloquea un monto mayor que el saldo', async () => {
    const { user } = setup(`/receivables/${FIRST}`)
    await openFromDetail(user)
    // Con el foco dentro, el monto se ve sin formato.
    expect(amount().value).toBe('18500.00')
    const date = within(dialog()).getByLabelText(/^Fecha/) as HTMLInputElement
    expect(date.value).toBe(todayIso())
    expect(date.max).toBe(todayIso())
    expect(date.min).toBe(screen.getByText('Fecha de emisión', { selector: 'dt' }).nextElementSibling?.textContent?.split('/').reverse().join('-'))
    expect(within(dialog()).getByText(/Saldo después del cobro/).textContent).toBe('Saldo después del cobro: RD$ 0.00')

    await user.clear(amount())
    await user.type(amount(), '1000.10')
    expect(within(dialog()).getByText(/Saldo después del cobro/).textContent).toBe('Saldo después del cobro: RD$ 17,499.90')

    await user.clear(amount())
    await user.type(amount(), '18500.01')
    expect(await within(dialog()).findByText(AMOUNT_OVER_BALANCE)).toBeTruthy()
    expect(submit().disabled).toBe(true)
    await user.click(within(dialog()).getByRole('button', { name: 'Saldo completo' }))
    expect(amount().value).toBe('18,500.00')
    expect(submit().disabled).toBe(false)
  })

  it('la referencia es obligatoria con transferencia', async () => {
    const { user } = setup(`/receivables/${FIRST}`)
    await openFromDetail(user)
    await user.selectOptions(within(dialog()).getByLabelText(/^Método/), 'Transferencia')
    await user.click(submit())
    expect(await within(dialog()).findByText('Es obligatoria con transferencia o cheque')).toBeTruthy()
  })

  it('doble clic: un solo cobro; tras el éxito, toast, cierra y refresca saldo e historial', async () => {
    const keys: (string | null)[] = []
    const { user } = setup(`/receivables/${FIRST}`)
    server.use(http.post(PAYMENTS_URL, ({ request }) => { keys.push(request.headers.get('Idempotency-Key')) }))
    await openFromDetail(user)
    await user.clear(amount())
    await user.type(amount(), '500')
    await user.dblClick(submit())
    expect(await screen.findByText('Cobro REC-000007 registrado')).toBeTruthy()
    expect(keys).toHaveLength(1)
    expect(screen.queryByRole('dialog')).toBeNull()
    await waitFor(() => expect(indicator('Saldo')).toBe('RD$ 18,000.00'))
    expect(screen.getByText('REC-000007')).toBeTruthy()
    expect(screen.getByText('Usuario de prueba')).toBeTruthy()
  })

  it('409: relee la cuenta y avisa que la factura cambió', async () => {
    const { user } = setup(`/receivables/${FIRST}`)
    await openFromDetail(user)
    await payElsewhere(FIRST, '8500.00')
    await user.clear(amount())
    await user.type(amount(), '100')
    await user.click(submit())
    expect(await within(dialog()).findByText(CHANGED)).toBeTruthy()
    // El saldo nuevo llega con la relectura; con él (y la versión nueva) el cobro ya pasa.
    expect(await within(dialog()).findByText('RD$ 10,000.00')).toBeTruthy()
    await user.click(submit())
    expect(await screen.findByText('Cobro REC-000008 registrado')).toBeTruthy()
  })

  it('504: "Reintentar" repite el cobro con la misma Idempotency-Key, sin duplicarlo', async () => {
    const keys: (string | null)[] = []
    const { user } = setup(`/receivables/${FIRST}`)
    server.use(http.post(PAYMENTS_URL, ({ request }) => {
      keys.push(request.headers.get('Idempotency-Key'))
      if (keys.length === 1) return fail(504)
    }))
    await openFromDetail(user)
    await user.click(submit())
    expect(await within(dialog()).findByText(UNCERTAIN)).toBeTruthy()
    await user.click(within(dialog()).getByRole('button', { name: 'Reintentar' }))
    expect(await screen.findByText('Cobro REC-000007 registrado')).toBeTruthy()
    expect(keys).toHaveLength(2)
    expect(keys[1]).toBe(keys[0])
    expect(keys[0]).toMatch(/^[0-9a-f-]{36}$/)
  })

  it('cada apertura del modal usa una clave nueva', async () => {
    const keys: (string | null)[] = []
    const { user } = setup(`/receivables/${FIRST}`)
    server.use(http.post(PAYMENTS_URL, ({ request }) => { keys.push(request.headers.get('Idempotency-Key')) }))
    await openFromDetail(user)
    await user.clear(amount())
    await user.type(amount(), '10')
    await user.click(submit())
    await screen.findByText('Cobro REC-000007 registrado')
    await user.click(await screen.findByRole('button', { name: 'Registrar cobro' }))
    await within(dialog()).findByLabelText(/^Monto/)
    await user.clear(amount())
    await user.type(amount(), '10')
    await user.click(submit())
    await screen.findByText('Cobro REC-000008 registrado')
    expect(new Set(keys).size).toBe(2)
  })

  it('foco: entra en el monto, Escape cierra y vuelve al botón que lo abrió', async () => {
    const { user } = setup(`/receivables/${FIRST}`)
    const opener = await openFromDetail(user)
    expect(document.activeElement).toBe(amount())
    await user.keyboard('{Escape}')
    expect(screen.queryByRole('dialog')).toBeNull()
    expect(document.activeElement).toBe(opener)
  })

  it('desde el listado: solo en filas con saldo, y el toast al terminar', async () => {
    const { user } = setup('/receivables?includePaid=true')
    await screen.findByText('Mostrando 15 de 15 registros')
    const paidRow = within(screen.getByRole('table')).getAllByText('Pagada')[0].closest('tr') as HTMLElement
    expect(within(paidRow).queryByRole('button', { name: 'Registrar cobro' })).toBeNull()
    const row = screen.getByText('FAC-900001').closest('tr') as HTMLElement
    await user.click(within(row).getByRole('button', { name: 'Registrar cobro' }))
    await within(dialog()).findByLabelText(/^Monto/)
    await user.click(submit())
    expect(await screen.findByText('Cobro REC-000007 registrado')).toBeTruthy()
    await waitFor(() => expect(within(screen.getByText('FAC-900001').closest('tr') as HTMLElement).getByText('Pagada')).toBeTruthy())
  })
})

describe('permisos', () => {
  it('CASHIER: ve y cobra', async () => {
    setup(`/receivables/${FIRST}`, { permissions: CASHIER })
    expect(await screen.findByRole('button', { name: 'Registrar cobro' })).toBeTruthy()
    expect(screen.getByText(NO_PAYMENTS)).toBeTruthy()
  })

  it.each([['BILLER', BILLER], ['ACCOUNTANT', ACCOUNTANT]])('%s: ve el listado y la ficha, pero no cobra', async (_role, permissions) => {
    setup('/receivables', { permissions })
    await screen.findByText('Mostrando 13 de 13 registros')
    expect(screen.queryByRole('button', { name: 'Registrar cobro' })).toBeNull()
    cleanupAndOpen(`/receivables/${FIRST}`, permissions)
    await screen.findByRole('heading', { name: 'FAC-900001 · Sarai Rodríguez' })
    expect(screen.queryByRole('button', { name: 'Registrar cobro' })).toBeNull()
    expect(screen.getByText(NO_PAYMENTS)).toBeTruthy()
  })

  it('sin PAYMENTS_READ: no ve el historial, sino un aviso', async () => {
    setup(`/receivables/${PARTIAL}`, { permissions: ['RECEIVABLES_READ'] })
    expect(await screen.findByText(NO_PAYMENTS_ACCESS)).toBeTruthy()
    expect(screen.queryByText('REC-000001')).toBeNull()
  })

  it('sin RECEIVABLES_READ: sin menú y "Sin acceso"; con el flag apagado, "Página no encontrada"', async () => {
    setup('/receivables', { permissions: ['INVOICES_READ'] })
    expect(await screen.findByRole('heading', { name: /acceso/i })).toBeTruthy()
    expect(screen.queryByRole('link', { name: 'Cuentas por cobrar' })).toBeNull()
  })

  it('con el flag apagado, la ruta no existe', async () => {
    vi.stubEnv('VITE_FEATURE_RECEIVABLES', 'false')
    setup('/receivables')
    expect(await screen.findByText(/no encontrada/i)).toBeTruthy()
  })
})

/** Vuelve a montar en otra ruta con los mismos permisos (dos pantallas en un mismo test). */
function cleanupAndOpen(entry: string, permissions: string[]) {
  cleanup()
  setup(entry, { permissions })
}
