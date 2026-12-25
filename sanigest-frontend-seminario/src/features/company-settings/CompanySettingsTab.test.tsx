// @vitest-environment jsdom
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { makeStore } from '@/app/store'
import { tokenReceived } from '@/features/auth/authSlice'
import { companySelected } from '@/features/company/activeCompanySlice'
import { TeamPage } from '@/features/team/TeamPage'
import { mockActorBackend } from '@/features/team/support/renderTeam'
import { createCompanySettingsHandlers, resetCompanySettingsMock, simulateConcurrentSave } from './support/companySettingsBackend'
import { NotFoundPage } from '@/pages/pages'
import type { Role } from '@/shared/types/session'
import { apiUrl, fail, server } from '@/test/server'
import { CompanySettingsRoute } from './CompanySettingsTab'
import { MESSAGES } from './model/messages'

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => {
  vi.stubEnv('VITE_FEATURE_COMPANY_SETTINGS', 'true')
})
afterEach(() => {
  server.resetHandlers()
  resetCompanySettingsMock()
  vi.unstubAllEnvs()
})
afterAll(() => server.close())

const EDITOR = ['COMPANY_READ', 'COMPANY_SETTINGS_READ', 'COMPANY_SETTINGS_UPDATE', 'MEMBERS_READ', 'INVITATIONS_READ']

/** Backend: el actor y la configuración simulada por los mismos handlers que usa el navegador (sin latencia). */
function setup(role: Role = 'ADMIN', permissions = EDITOR) {
  mockActorBackend(role, permissions)
  server.use(...createCompanySettingsHandlers({ latencyMs: 0, resolveCompanyName: async () => 'Ferretería Sol' }))
}

function renderSettings(path = '/team/settings') {
  const store = makeStore()
  store.dispatch(tokenReceived('t'))
  store.dispatch(companySelected(1))
  const router = createMemoryRouter([
    {
      path: '/team',
      element: <TeamPage />,
      children: [
        { path: 'company', element: <p>Datos de la empresa</p> },
        { path: 'settings', element: <CompanySettingsRoute /> },
        { path: 'members', element: null },
        { path: 'invitations', element: null },
      ],
    },
    { path: '*', element: <NotFoundPage /> },
  ], { initialEntries: [path] })
  render(<Provider store={store}><RouterProvider router={router} /></Provider>)
  return { router }
}

const subtab = (name: RegExp) => screen.getByRole('tab', { name })
const field = (label: RegExp | string) => screen.getByLabelText(label) as HTMLInputElement
const save = () => userEvent.click(screen.getByRole('button', { name: 'Guardar configuración' }))

/** Espera la carga y entra en modo edición (los campos empiezan deshabilitados). */
async function loaded() {
  await userEvent.click(await screen.findByRole('button', { name: 'Editar' }))
}

describe('CompanySettingsTab', () => {
  it('carga la configuración en la pestaña, en el orden de la maqueta', async () => {
    setup()
    renderSettings()
    await loaded()
    const teamTabs = within(screen.getByRole('tablist', { name: 'Empresa y equipo' })).getAllByRole('tab')
    expect(teamTabs.map((t) => t.textContent)).toEqual(['Mi empresa', 'Configuración', 'Comprobantes', 'Usuarios', 'Invitaciones'])
    expect(screen.getByRole('heading', { name: 'Configuración de empresa' })).toBeTruthy()
    const subtabs = within(screen.getByRole('tablist', { name: 'Configuración' })).getAllByRole('tab')
    expect(subtabs.map((t) => t.textContent)).toEqual(['General', 'Fiscal', 'Finanzas', 'Inventario', 'Documentos'])
    expect(subtab(/^General/).getAttribute('aria-selected')).toBe('true')
    expect((screen.getByLabelText(/^Idioma/) as HTMLSelectElement).selectedOptions[0].textContent).toBe('Español')
    expect(field('Zona horaria').value).toBe('America/Santo_Domingo')
    expect(field('Zona horaria').readOnly).toBe(true)
    expect(field(/^Decimales/).value).toBe('2')
    expect(field(/^Tasa general ITBIS \(%\)/).value).toBe('18')
    expect(field('Comprobantes autorizados').value).toBe('')
    expect(field('Caja general (RD$)').value).toBe('0')
    expect(field(/^Plazo habitual de crédito/).value).toBe('30')
    expect(field('Almacén principal').value).toBe('Almacén general')
    expect(field('Nombre en facturas').value).toBe('Ferretería Sol')
    expect(field(/^Prefijo cotizaciones/).value).toBe('COT-')
    expect(field('Mostrar logo').checked).toBe(true)
    expect(screen.getByText('Datos de apertura y preferencias.')).toBeTruthy()
    expect(screen.queryByText(/Cambios temporales de demostración/)).toBeNull()
    // Solo la sección activa está visible, con su h3.
    const visible = Array.from(document.querySelectorAll('section[data-section]')).filter((el) => !el.hasAttribute('hidden'))
    expect(visible).toHaveLength(1)
    expect(within(visible[0] as HTMLElement).getByRole('heading', { level: 3 }).textContent).toBe('General')
  })

  it('cambiar de subpestaña conserva lo escrito, la guarda en ?section= y marca los cambios', async () => {
    setup()
    const { router } = renderSettings()
    await loaded()
    await userEvent.click(subtab(/^Documentos/))
    expect(router.state.location.search).toBe('?section=documents')
    await userEvent.clear(field('Pie de factura'))
    await userEvent.type(field('Pie de factura'), 'Vuelva pronto')
    expect(subtab(/^Documentos/).getAttribute('aria-label')).toBe('Documentos (con cambios sin guardar)')

    await userEvent.click(subtab(/^General/))
    expect(field('Pie de factura').closest('section')?.hasAttribute('hidden')).toBe(true)
    await userEvent.click(subtab(/^Documentos/))
    expect(field('Pie de factura').value).toBe('Vuelva pronto')
    expect(subtab(/^General/).getAttribute('aria-label')).toBeNull()
  })

  it('abre la subpestaña de la URL y pasa los prefijos a mayúsculas al escribir', async () => {
    setup()
    renderSettings('/team/settings?section=documents')
    await loaded()
    expect(subtab(/^Documentos/).getAttribute('aria-selected')).toBe('true')
    await userEvent.clear(field(/^Prefijo recibos/))
    await userEvent.type(field(/^Prefijo recibos/), 'rc-1')
    expect(field(/^Prefijo recibos/).value).toBe('RC-1')
  })

  it('con errores marca la subpestaña, la abre y enfoca el campo', async () => {
    setup()
    renderSettings('/team/settings?section=general')
    await loaded()
    await userEvent.click(subtab(/^Inventario/))
    await userEvent.clear(field('Almacén principal'))
    await userEvent.click(subtab(/^General/))
    await save()

    await waitFor(() => expect(screen.getByRole('tab', { name: /^Inventario \(con errores\)/ }).getAttribute('aria-selected')).toBe('true'))
    expect(screen.getByText('Es obligatorio')).toBeTruthy()
    await waitFor(() => expect(document.activeElement).toBe(field('Almacén principal')))
  })

  it('guarda con éxito y limpia las marcas de cambios', async () => {
    setup()
    const puts: unknown[] = []
    server.events.on('request:start', ({ request }) => {
      if (request.method === 'PUT') void request.clone().json().then((b) => puts.push(b))
    })
    renderSettings()
    await loaded()
    await userEvent.click(subtab(/^Finanzas/))
    await userEvent.type(field('Caja general (RD$)'), '1,500.5')
    await userEvent.click(subtab(/^Inventario/))
    await userEvent.clear(field('Almacén principal'))
    await userEvent.type(field('Almacén principal'), 'Almacén central')
    expect(subtab(/^Finanzas/).getAttribute('aria-label')).toMatch(/con cambios sin guardar/)
    await save()

    expect(await screen.findByText(MESSAGES.saved)).toBeTruthy()
    expect(subtab(/^Finanzas/).getAttribute('aria-label')).toBeNull()
    expect(subtab(/^Inventario/).getAttribute('aria-label')).toBeNull()
    expect(field('Almacén principal').value).toBe('Almacén central')
    server.events.removeAllListeners()
    const body = puts[0] as { version: number; finance: { openingCash: string }; fiscal: unknown }
    expect(body.version).toBe(1)
    expect(body.finance.openingCash).toBe('1500.50')
    expect(body.fiscal).toEqual({ itbisRate: '18.00', invoicingMode: 'UNSET', enabledReceiptTypes: [] })

    // La versión nueva viaja en el siguiente guardado (no hay 409).
    await userEvent.click(screen.getByRole('button', { name: 'Editar' }))
    await userEvent.clear(field('Almacén principal'))
    await userEvent.type(field('Almacén principal'), 'Almacén norte')
    await save()
    await waitFor(() => expect(screen.getByText(MESSAGES.saved)).toBeTruthy())
    expect(screen.queryByText(MESSAGES.conflict)).toBeNull()
  })

  it('400 con campo anidado: lo asigna al campo y abre su subpestaña', async () => {
    setup()
    server.use(http.put(apiUrl('/companies/:id/settings'), () =>
      fail(400, 'Error de validación', 'finance.openingCash: Excede el máximo permitido; otro: Algo más')))
    renderSettings()
    await loaded()
    await userEvent.click(subtab(/^Documentos/))
    await userEvent.type(field('Pie de factura'), '!')
    await save()

    // El error se marca antes de que la navegación (asíncrona) a ?section=finance seleccione la subpestaña.
    await waitFor(() => expect(screen.getByRole('tab', { name: /^Finanzas \(con errores\)/ }).getAttribute('aria-selected')).toBe('true'))
    expect(screen.getByText('Excede el máximo permitido')).toBeTruthy()
    expect(screen.getByRole('alert').textContent).toContain('otro: Algo más')
    await waitFor(() => expect(document.activeElement).toBe(field('Caja general (RD$)')))
  })

  it('409: "Seguir editando" conserva lo escrito y "Cargar la versión actual" lo descarta', async () => {
    setup()
    renderSettings('/team/settings?section=inventory')
    await loaded()
    simulateConcurrentSave(1)
    await userEvent.clear(field('Almacén principal'))
    await userEvent.type(field('Almacén principal'), 'Mío')
    await save()

    expect(await screen.findByText(MESSAGES.conflict)).toBeTruthy()
    await userEvent.click(screen.getByRole('button', { name: 'Seguir editando' }))
    expect(screen.queryByText(MESSAGES.conflict)).toBeNull()
    expect(field('Almacén principal').value).toBe('Mío')

    await save()
    expect(await screen.findByText(MESSAGES.conflict)).toBeTruthy()
    await userEvent.click(screen.getByRole('button', { name: 'Cargar la versión actual' }))
    await waitFor(() => expect(screen.queryByText(MESSAGES.conflict)).toBeNull())
    expect(field('Almacén principal').value).toBe('Almacén general')

    // Con la versión recargada ya se puede guardar.
    await userEvent.clear(field('Almacén principal'))
    await userEvent.type(field('Almacén principal'), 'Mío')
    await save()
    expect(await screen.findByText(MESSAGES.saved)).toBeTruthy()
  })

  it('403 y 504 muestran su mensaje; tras el 504 recarga lo del servidor', async () => {
    setup()
    let status = 403
    server.use(http.put(apiUrl('/companies/:id/settings'), () => fail(status)))
    renderSettings('/team/settings?section=inventory')
    await loaded()
    await userEvent.type(field('Almacén principal'), ' 2')
    await save()
    expect(await screen.findByText(MESSAGES.forbidden)).toBeTruthy()

    status = 504
    await save()
    expect(await screen.findByText(MESSAGES.uncertain)).toBeTruthy()
    await waitFor(() => expect(field('Almacén principal').value).toBe('Almacén general'))
  })

  it('modo edición: deshabilitado al cargar, conserva todas las subpestañas y se bloquea al guardar', async () => {
    setup()
    renderSettings()
    await screen.findByRole('button', { name: 'Editar' })
    expect(field(/^Idioma/).matches(':disabled')).toBe(true)
    expect(screen.queryByRole('button', { name: 'Guardar configuración' })).toBeNull()

    await loaded()
    expect(field(/^Idioma/).matches(':disabled')).toBe(false)

    await userEvent.click(subtab(/Inventario/))
    await userEvent.clear(field('Almacén principal'))
    await userEvent.type(field('Almacén principal'), 'Almacén norte')
    await userEvent.click(subtab(/Documentos/))
    await userEvent.clear(field('Pie de factura'))
    await userEvent.type(field('Pie de factura'), 'Vuelva pronto')
    await userEvent.click(subtab(/Inventario/))
    expect(field('Almacén principal').value).toBe('Almacén norte')

    await save()
    expect(await screen.findByText(MESSAGES.saved)).toBeTruthy()
    expect(field('Almacén principal').matches(':disabled')).toBe(true)
    expect(field('Almacén principal').value).toBe('Almacén norte')
    await userEvent.click(subtab(/Documentos/))
    expect(field('Pie de factura').value).toBe('Vuelva pronto')
    expect(screen.getByRole('button', { name: 'Editar' })).toBeTruthy()
  })

  it('cancelar descarta los cambios de todas las subpestañas y vuelve a deshabilitar', async () => {
    setup()
    renderSettings()
    await loaded()
    await userEvent.click(subtab(/Inventario/))
    await userEvent.clear(field('Almacén principal'))
    await userEvent.type(field('Almacén principal'), 'Otro')
    await userEvent.click(screen.getByRole('button', { name: 'Cancelar' }))
    expect(field('Almacén principal').value).toBe('Almacén general')
    expect(field('Almacén principal').matches(':disabled')).toBe(true)
  })

  it('sin permiso de edición (ACCOUNTANT): solo lectura y sin "Guardar"', async () => {
    setup('ACCOUNTANT', ['COMPANY_READ', 'COMPANY_SETTINGS_READ'])
    renderSettings()
    await screen.findByLabelText('Almacén principal')
    expect(screen.queryByRole('button', { name: 'Guardar configuración' })).toBeNull()
    expect(screen.queryByRole('button', { name: 'Editar' })).toBeNull()
    expect(field('Almacén principal').matches(':disabled')).toBe(true)
    expect(field('Caja general (RD$)').matches(':disabled')).toBe(true)
    expect(field('Mostrar logo').matches(':disabled')).toBe(true)
  })

  it('al salir de la pestaña con cambios pide confirmación', async () => {
    setup()
    const { router } = renderSettings('/team/settings?section=inventory')
    await loaded()
    await userEvent.type(field('Almacén principal'), ' 2')
    await userEvent.click(screen.getByRole('tab', { name: 'Mi empresa' }))

    const dialog = await screen.findByRole('dialog', { name: '¿Descartar los cambios?' })
    await userEvent.click(within(dialog).getByRole('button', { name: 'Seguir editando' }))
    expect(router.state.location.pathname).toBe('/team/settings')
    expect(field('Almacén principal').value).toBe('Almacén general 2')

    await userEvent.click(screen.getByRole('tab', { name: 'Mi empresa' }))
    await userEvent.click(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Descartar cambios' }))
    expect(await screen.findByText('Datos de la empresa')).toBeTruthy()
  })

  it('sin cambios sale sin preguntar', async () => {
    setup()
    renderSettings()
    await loaded()
    await userEvent.click(screen.getByRole('tab', { name: 'Mi empresa' }))
    expect(await screen.findByText('Datos de la empresa')).toBeTruthy()
  })

  it('404 del backend: la configuración aún no está disponible', async () => {
    mockActorBackend('ADMIN', EDITOR)
    server.use(http.get(apiUrl('/companies/:id/settings'), () => fail(404)))
    renderSettings()
    expect(await screen.findByText(MESSAGES.notAvailable)).toBeTruthy()
  })

  it('comprobantes como texto: normaliza al guardar y rechaza valores fuera de la lista', async () => {
    setup()
    const puts: { fiscal: { enabledReceiptTypes: string[]; itbisRate: string } }[] = []
    server.events.on('request:start', ({ request }) => {
      if (request.method === 'PUT') void request.clone().json().then((b) => puts.push(b))
    })
    renderSettings('/team/settings?section=fiscal')
    await loaded()
    await userEvent.type(field('Comprobantes autorizados'), 'B03')
    await save()
    expect(await screen.findByText('Valores permitidos: B01, B02, B04, B14, B15')).toBeTruthy()
    expect(screen.getByRole('tab', { name: /^Fiscal \(con errores\)/ })).toBeTruthy()

    await userEvent.clear(field('Comprobantes autorizados'))
    await userEvent.type(field('Comprobantes autorizados'), 'b01 b02,B01')
    await userEvent.clear(field(/^Tasa general ITBIS \(%\)/))
    await userEvent.type(field(/^Tasa general ITBIS \(%\)/), '16')
    await save()
    expect(await screen.findByText(MESSAGES.saved)).toBeTruthy()
    server.events.removeAllListeners()
    expect(puts[0].fiscal.enabledReceiptTypes).toEqual(['B01', 'B02'])
    expect(puts[0].fiscal.itbisRate).toBe('16.00')
    expect(field('Comprobantes autorizados').value).toBe('B01, B02')
  })

  it('decimales y plazo se eligen de una lista y se envían como números', async () => {
    setup()
    const puts: { general: { quantityDecimals: number }; finance: { defaultCreditTermDays: number } }[] = []
    server.events.on('request:start', ({ request }) => {
      if (request.method === 'PUT') void request.clone().json().then((b) => puts.push(b))
    })
    renderSettings('/team/settings?section=finance')
    await loaded()
    const plazo = screen.getByLabelText(/^Plazo habitual de crédito/) as HTMLSelectElement
    expect([...plazo.options].map((o) => o.value)).toEqual(['15', '30', '45', '60', '90'])
    await userEvent.selectOptions(plazo, '45')
    await userEvent.selectOptions(screen.getByLabelText(/^Decimales/), '4')
    await save()
    expect(await screen.findByText(MESSAGES.saved)).toBeTruthy()
    server.events.removeAllListeners()
    expect(puts[0].finance.defaultCreditTermDays).toBe(45)
    expect(puts[0].general.quantityDecimals).toBe(4)
  })
})

describe('flag VITE_FEATURE_COMPANY_SETTINGS', () => {
  it('apagado: sin pestaña y la ruta responde "No encontrado"', async () => {
    vi.stubEnv('VITE_FEATURE_COMPANY_SETTINGS', 'false')
    setup()
    renderSettings('/team/settings')
    expect(await screen.findByText('Página no encontrada')).toBeTruthy()
    await waitFor(() => expect(screen.getAllByRole('tab').length).toBeGreaterThan(0))
    expect(screen.queryByRole('tab', { name: 'Configuración' })).toBeNull()
    expect(screen.queryByRole('heading', { name: 'Configuración de empresa' })).toBeNull()
  })

  it('encendido, sin COMPANY_SETTINGS_READ (p. ej. CASHIER): sin pestaña', async () => {
    setup('CASHIER', ['COMPANY_READ', 'MEMBERS_READ'])
    renderSettings('/team/members')
    expect(await screen.findByRole('tab', { name: 'Usuarios' })).toBeTruthy()
    expect(screen.queryByRole('tab', { name: 'Configuración' })).toBeNull()
  })
})
