// @vitest-environment jsdom
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { makeStore } from '@/store/store'
import { tokenReceived } from '@/store/slices/authSlice'
import { companySelected } from '@/store/slices/activeCompanySlice'
import { TeamPage } from '@/pages/team/TeamPage'
import { mockActorBackend } from '@/test/renderTeam'
import { createCompanySettingsHandlers, resetCompanySettingsMock, simulateConcurrentSave } from '@/test/companySettingsBackend'
import { NotFoundPage } from '@/components/common/StatusPages'
import type { Role } from '@/types/membership'
import { apiUrl, fail, server } from '@/test/server'
import { CompanySettingsRoute } from './CompanySettingsTab'
import { MESSAGES } from '@/constants/companySettings'
import { parseAlertDays } from '@/schemas/companySettings'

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

const EDITOR = ['COMPANY_READ', 'COMPANY_SETTINGS_READ', 'DGII_MODULES', 'COMPANY_SETTINGS_UPDATE', 'MEMBERS_READ', 'INVITATIONS_READ']

/** Backend: the actor and the settings simulated by the same handlers the browser uses (without latency). */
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

it('with English off, the only language is Spanish', async () => {
  setup()
  renderSettings('/team/settings?section=general')
  await openLoadedForm()
  expect(within(screen.getByRole('combobox', { name: /Idioma/ })).getAllByRole('option').map((option) => option.textContent)).toEqual(['Español'])
})

const NEGATIVE_STOCK = 'Permitir vender más de lo que hay en existencia'
const LOW_STOCK = 'Avisar en el inicio cuando un producto llegue a su mínimo'
const CONTACT = 'Mostrar el correo de la empresa en los documentos'
const getSubtab = (name: RegExp) => screen.getByRole('tab', { name })
const getField = (label: RegExp | string) => screen.getByLabelText(label) as HTMLInputElement
const saveSettings = () => userEvent.click(screen.getByRole('button', { name: 'Guardar configuración' }))

/** Waits for the load and enters edit mode (the fields start disabled). */
async function openLoadedForm() {
  await userEvent.click(await screen.findByRole('button', { name: 'Editar' }))
}

describe('CompanySettingsTab', () => {
  it('loads the settings in the tab, in the mockup order', async () => {
    setup()
    renderSettings()
    await openLoadedForm()
    const teamTabs = within(screen.getByRole('tablist', { name: 'Empresa y equipo' })).getAllByRole('tab')
    expect(teamTabs.map((teamTab) => teamTab.textContent)).toEqual(['Mi empresa', 'Configuración', 'Módulos', 'Comprobantes', 'Usuarios', 'Invitaciones'])
    expect(screen.getByRole('heading', { name: 'Configuración de empresa' })).toBeTruthy()
    const subtabs = within(screen.getByRole('tablist', { name: 'Configuración' })).getAllByRole('tab')
    expect(subtabs.map((tab) => tab.textContent)).toEqual(['General', 'Fiscal', 'Finanzas', 'Inventario', 'Documentos'])
    expect(getSubtab(/^General/).getAttribute('aria-selected')).toBe('true')
    expect((screen.getByLabelText(/^Idioma/) as HTMLSelectElement).selectedOptions[0].textContent).toBe('Español')
    expect(getField('Zona horaria').value).toBe('America/Santo_Domingo')
    expect(getField('Zona horaria').readOnly).toBe(true)
    expect(getField(/^Decimales/).value).toBe('2')
    expect(getField(/^Tasa general ITBIS/).value).toBe('18.00')
    expect(getField('B01 · Crédito fiscal').checked).toBe(false)
    expect(getField(/^Plazo habitual de crédito/).value).toBe('30')
    expect(getField(LOW_STOCK).checked).toBe(true)
    expect(getField('Nombre en facturas').value).toBe('Ferretería Sol')
    expect(getField(/^Prefijo cotizaciones/).value).toBe('COT-')
    expect(getField(CONTACT).checked).toBe(true)
    expect(screen.getByRole('link', { name: 'Ingresos y egresos', hidden: true }).getAttribute('href')).toBe('/movements')
    expect(screen.getByText('Preferencias de la empresa.')).toBeTruthy()
    expect(screen.queryByText(/Cambios temporales de demostración/)).toBeNull()
    // Only the active section is visible, with its h3.
    const visible = Array.from(document.querySelectorAll('section[data-section]')).filter((element) => !element.hasAttribute('hidden'))
    expect(visible).toHaveLength(1)
    expect(within(visible[0] as HTMLElement).getByRole('heading', { level: 3 }).textContent).toBe('General')
  })

  it('switching subtab keeps what was typed, stores it in ?section= and marks the changes', async () => {
    setup()
    const { router } = renderSettings()
    await openLoadedForm()
    await userEvent.click(getSubtab(/^Documentos/))
    expect(router.state.location.search).toBe('?section=documents')
    await userEvent.clear(getField('Pie de factura'))
    await userEvent.type(getField('Pie de factura'), 'Vuelva pronto')
    expect(getSubtab(/^Documentos/).getAttribute('aria-label')).toBe('Documentos (con cambios sin guardar)')

    await userEvent.click(getSubtab(/^General/))
    expect(getField('Pie de factura').closest('section')?.hasAttribute('hidden')).toBe(true)
    await userEvent.click(getSubtab(/^Documentos/))
    expect(getField('Pie de factura').value).toBe('Vuelva pronto')
    expect(getSubtab(/^General/).getAttribute('aria-label')).toBeNull()
  })

  it('opens the subtab from the URL and uppercases the prefixes while typing', async () => {
    setup()
    renderSettings('/team/settings?section=documents')
    await openLoadedForm()
    expect(getSubtab(/^Documentos/).getAttribute('aria-selected')).toBe('true')
    await userEvent.clear(getField(/^Prefijo recibos/))
    await userEvent.type(getField(/^Prefijo recibos/), 'rc-1')
    expect(getField(/^Prefijo recibos/).value).toBe('RC-1')
  })

  it('with errors it marks the subtab, opens it and focuses the field', async () => {
    setup()
    renderSettings('/team/settings?section=general')
    await openLoadedForm()
    await userEvent.click(getSubtab(/^Documentos/))
    await userEvent.clear(getField(/^Prefijo recibos/))
    await userEvent.click(getSubtab(/^General/))
    await saveSettings()

    await waitFor(() => expect(screen.getByRole('tab', { name: /^Documentos \(con errores\)/ }).getAttribute('aria-selected')).toBe('true'))
    expect(screen.getByText('Es obligatorio')).toBeTruthy()
    await waitFor(() => expect(document.activeElement).toBe(getField(/^Prefijo recibos/)))
  })

  it('saves successfully and clears the change marks', async () => {
    setup()
    const puts: unknown[] = []
    server.events.on('request:start', ({ request }) => {
      if (request.method === 'PUT') void request.clone().json().then((body) => puts.push(body))
    })
    renderSettings()
    await openLoadedForm()
    await userEvent.click(getSubtab(/^Finanzas/))
    await userEvent.selectOptions(getField(/^Plazo habitual de crédito/), '60')
    await userEvent.click(getSubtab(/^Documentos/))
    await userEvent.clear(getField('Nombre en facturas'))
    await userEvent.type(getField('Nombre en facturas'), 'Ferretería Central')
    expect(getSubtab(/^Finanzas/).getAttribute('aria-label')).toMatch(/con cambios sin guardar/)
    await saveSettings()

    expect(await screen.findByText(MESSAGES.saved)).toBeTruthy()
    expect(getSubtab(/^Finanzas/).getAttribute('aria-label')).toBeNull()
    expect(getSubtab(/^Documentos/).getAttribute('aria-label')).toBeNull()
    expect(getField('Nombre en facturas').value).toBe('Ferretería Central')
    server.events.removeAllListeners()
    const body = puts[0] as { version: number; finance: unknown; fiscal: unknown }
    expect(body.version).toBe(1)
    expect(body.finance).toEqual({ defaultCreditTermDays: 60 })
    expect(body.fiscal).toEqual({ itbisRate: '18.00', invoicingMode: 'UNSET', enabledReceiptTypes: [] })

    // The new version travels in the next save (there is no 409).
    await userEvent.click(screen.getByRole('button', { name: 'Editar' }))
    await userEvent.clear(getField('Nombre en facturas'))
    await userEvent.type(getField('Nombre en facturas'), 'Ferretería Norte')
    await saveSettings()
    await waitFor(() => expect(screen.getByText(MESSAGES.saved)).toBeTruthy())
    expect(screen.queryByText(MESSAGES.conflict)).toBeNull()
  })

  it('400 with a nested field: assigns it to the field and opens its subtab', async () => {
    setup()
    server.use(http.put(apiUrl('/companies/:id/settings'), () =>
      fail(400, 'Error de validación', 'finance.defaultCreditTermDays: Excede el máximo permitido; otro: Algo más')))
    renderSettings()
    await openLoadedForm()
    await userEvent.click(getSubtab(/^Documentos/))
    await userEvent.type(getField('Pie de factura'), '!')
    await saveSettings()

    // The error is marked before the (asynchronous) navigation to ?section=finance selects the subtab.
    await waitFor(() => expect(screen.getByRole('tab', { name: /^Finanzas \(con errores\)/ }).getAttribute('aria-selected')).toBe('true'))
    expect(screen.getByText('Excede el máximo permitido')).toBeTruthy()
    expect(screen.getByRole('alert').textContent).toBe('Algo más')
    await waitFor(() => expect(document.activeElement).toBe(getField(/^Plazo habitual de crédito/)))
  })

  it('409: "Seguir editando" keeps what was typed and "Cargar la versión actual" discards it', async () => {
    setup()
    renderSettings('/team/settings?section=documents')
    await openLoadedForm()
    simulateConcurrentSave(1)
    await userEvent.clear(getField('Nombre en facturas'))
    await userEvent.type(getField('Nombre en facturas'), 'Mío')
    await saveSettings()

    expect(await screen.findByText(MESSAGES.conflict)).toBeTruthy()
    await userEvent.click(screen.getByRole('button', { name: 'Seguir editando' }))
    expect(screen.queryByText(MESSAGES.conflict)).toBeNull()
    expect(getField('Nombre en facturas').value).toBe('Mío')

    await saveSettings()
    expect(await screen.findByText(MESSAGES.conflict)).toBeTruthy()
    await userEvent.click(screen.getByRole('button', { name: 'Cargar la versión actual' }))
    await waitFor(() => expect(screen.queryByText(MESSAGES.conflict)).toBeNull())
    expect(getField('Nombre en facturas').value).toBe('Ferretería Sol')

    // With the reloaded version it can be saved.
    await userEvent.clear(getField('Nombre en facturas'))
    await userEvent.type(getField('Nombre en facturas'), 'Mío')
    await saveSettings()
    expect(await screen.findByText(MESSAGES.saved)).toBeTruthy()
  })

  it("403 and 504 show their message; after the 504 it reloads the server's data", async () => {
    setup()
    let status = 403
    server.use(http.put(apiUrl('/companies/:id/settings'), () => fail(status)))
    renderSettings('/team/settings?section=documents')
    await openLoadedForm()
    await userEvent.type(getField('Nombre en facturas'), ' 2')
    await saveSettings()
    expect(await screen.findByText(MESSAGES.forbidden)).toBeTruthy()

    status = 504
    await saveSettings()
    expect(await screen.findByText(MESSAGES.uncertain)).toBeTruthy()
    await waitFor(() => expect(getField('Nombre en facturas').value).toBe('Ferretería Sol'))
  })

  it('edit mode: disabled while loading, keeps every subtab and locks while saving', async () => {
    setup()
    renderSettings()
    await screen.findByRole('button', { name: 'Editar' })
    expect(getField(/^Idioma/).matches(':disabled')).toBe(true)
    expect(screen.queryByRole('button', { name: 'Guardar configuración' })).toBeNull()

    await openLoadedForm()
    expect(getField(/^Idioma/).matches(':disabled')).toBe(false)

    await userEvent.click(getSubtab(/Documentos/))
    await userEvent.clear(getField('Nombre en facturas'))
    await userEvent.type(getField('Nombre en facturas'), 'Ferretería Norte')
    await userEvent.click(getSubtab(/Inventario/))
    await userEvent.click(getField(LOW_STOCK))
    await userEvent.click(getSubtab(/Documentos/))
    await userEvent.clear(getField('Pie de factura'))
    await userEvent.type(getField('Pie de factura'), 'Vuelva pronto')
    await userEvent.click(getSubtab(/Inventario/))
    expect(getField(LOW_STOCK).checked).toBe(false)
    expect(getField('Nombre en facturas').value).toBe('Ferretería Norte')

    await saveSettings()
    expect(await screen.findByText(MESSAGES.saved)).toBeTruthy()
    expect(getField('Nombre en facturas').matches(':disabled')).toBe(true)
    expect(getField('Nombre en facturas').value).toBe('Ferretería Norte')
    await userEvent.click(getSubtab(/Documentos/))
    expect(getField('Pie de factura').value).toBe('Vuelva pronto')
    expect(screen.getByRole('button', { name: 'Editar' })).toBeTruthy()
  })

  it('cancel discards the changes in every subtab and disables again', async () => {
    setup()
    renderSettings()
    await openLoadedForm()
    await userEvent.click(getSubtab(/Documentos/))
    await userEvent.clear(getField('Nombre en facturas'))
    await userEvent.type(getField('Nombre en facturas'), 'Otro')
    await userEvent.click(screen.getByRole('button', { name: 'Cancelar' }))
    expect(getField('Nombre en facturas').value).toBe('Ferretería Sol')
    expect(getField('Nombre en facturas').matches(':disabled')).toBe(true)
  })

  it('without the edit permission (ACCOUNTANT): read-only and no "Guardar"', async () => {
    setup('ACCOUNTANT', ['COMPANY_READ', 'COMPANY_SETTINGS_READ'])
    renderSettings()
    await screen.findByLabelText('Nombre en facturas')
    expect(screen.queryByRole('button', { name: 'Guardar configuración' })).toBeNull()
    expect(screen.queryByRole('button', { name: 'Editar' })).toBeNull()
    expect(getField('Nombre en facturas').matches(':disabled')).toBe(true)
    expect(getField(/^Plazo habitual de crédito/).matches(':disabled')).toBe(true)
    expect(getField(CONTACT).matches(':disabled')).toBe(true)
  })

  it('leaving the tab with changes asks for confirmation', async () => {
    setup()
    const { router } = renderSettings('/team/settings?section=documents')
    await openLoadedForm()
    await userEvent.type(getField('Nombre en facturas'), ' 2')
    await userEvent.click(screen.getByRole('tab', { name: 'Mi empresa' }))

    const dialog = await screen.findByRole('dialog', { name: '¿Descartar los cambios?' })
    await userEvent.click(within(dialog).getByRole('button', { name: 'Seguir editando' }))
    expect(router.state.location.pathname).toBe('/team/settings')
    expect(getField('Nombre en facturas').value).toBe('Ferretería Sol 2')

    await userEvent.click(screen.getByRole('tab', { name: 'Mi empresa' }))
    await userEvent.click(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Descartar cambios' }))
    expect(await screen.findByText('Datos de la empresa')).toBeTruthy()
  })

  it('leaves without asking when there are no changes', async () => {
    setup()
    renderSettings()
    await openLoadedForm()
    await userEvent.click(screen.getByRole('tab', { name: 'Mi empresa' }))
    expect(await screen.findByText('Datos de la empresa')).toBeTruthy()
  })

  it('404 from the backend: the settings are not available yet', async () => {
    mockActorBackend('ADMIN', EDITOR)
    server.use(http.get(apiUrl('/companies/:id/settings'), () => fail(404)))
    renderSettings()
    expect(await screen.findByText(MESSAGES.notAvailable)).toBeTruthy()
  })

  it('receipts: ticked in a list and sent in their order', async () => {
    setup()
    const puts: { fiscal: { enabledReceiptTypes: string[]; itbisRate: string } }[] = []
    server.events.on('request:start', ({ request }) => {
      if (request.method === 'PUT') void request.clone().json().then((body) => puts.push(body))
    })
    renderSettings('/team/settings?section=fiscal')
    await openLoadedForm()
    await userEvent.click(getField('B02 · Consumo'))
    await userEvent.click(getField('B01 · Crédito fiscal'))
    await userEvent.selectOptions(getField(/^Tasa general ITBIS/), '16%')
    await saveSettings()
    expect(await screen.findByText(MESSAGES.saved)).toBeTruthy()
    server.events.removeAllListeners()
    expect(puts[0].fiscal.enabledReceiptTypes).toEqual(['B01', 'B02'])
    expect(puts[0].fiscal.itbisRate).toBe('16.00')
    expect([getField('B01 · Crédito fiscal').checked, getField('B02 · Consumo').checked, getField('B15 · Gubernamental').checked]).toEqual([true, true, false])
  })

  it('selling without stock is off until it is ticked, and is sent', async () => {
    setup()
    const puts: { inventory: unknown }[] = []
    server.events.on('request:start', ({ request }) => {
      if (request.method === 'PUT') void request.clone().json().then((body) => puts.push(body))
    })
    renderSettings('/team/settings?section=inventory')
    await openLoadedForm()
    expect(getField(NEGATIVE_STOCK).checked).toBe(false)
    await userEvent.click(getField(NEGATIVE_STOCK))
    await saveSettings()
    expect(await screen.findByText(MESSAGES.saved)).toBeTruthy()
    server.events.removeAllListeners()
    expect(puts[0].inventory).toEqual({ lowStockAlert: true, allowNegativeStock: true, expiryAlertDays: [30, 15, 7] })
  })

  it('the days before expiry are typed with commas and sent as a list', async () => {
    setup()
    const puts: { inventory: { expiryAlertDays: number[] } }[] = []
    server.events.on('request:start', ({ request }) => {
      if (request.method === 'PUT') void request.clone().json().then((body) => puts.push(body))
    })
    renderSettings('/team/settings?section=inventory')
    await openLoadedForm()
    const days = getField(/^Avisar en el inicio antes de que venza un lote/)
    expect(parseAlertDays(days.value)).toEqual([30, 15, 7])
    for (const wrong of ['30, pronto', '0', '366', '7.5', '1,2,3,4,5,6']) {
      await userEvent.clear(days)
      await userEvent.type(days, wrong)
      await saveSettings()
      expect(await screen.findByText('Escribe hasta 5 números enteros entre 1 y 365, separados por comas')).toBeTruthy()
    }
    expect(puts).toEqual([])
    await userEvent.clear(days)
    await userEvent.type(days, '60, 10,')
    await saveSettings()
    expect(await screen.findByText(MESSAGES.saved)).toBeTruthy()
    server.events.removeAllListeners()
    expect(puts[0].inventory.expiryAlertDays).toEqual([60, 10])
  })

  it('decimals and term are chosen from a list and sent as numbers', async () => {
    setup()
    const puts: { general: { quantityDecimals: number }; finance: { defaultCreditTermDays: number } }[] = []
    server.events.on('request:start', ({ request }) => {
      if (request.method === 'PUT') void request.clone().json().then((body) => puts.push(body))
    })
    renderSettings('/team/settings?section=finance')
    await openLoadedForm()
    const term = screen.getByLabelText(/^Plazo habitual de crédito/) as HTMLSelectElement
    expect([...term.options].map((option) => option.value)).toEqual(['15', '30', '45', '60', '90'])
    await userEvent.selectOptions(term, '45')
    await userEvent.selectOptions(screen.getByLabelText(/^Decimales/), '4')
    await saveSettings()
    expect(await screen.findByText(MESSAGES.saved)).toBeTruthy()
    server.events.removeAllListeners()
    expect(puts[0].finance.defaultCreditTermDays).toBe(45)
    expect(puts[0].general.quantityDecimals).toBe(4)
  })
})

describe('VITE_FEATURE_COMPANY_SETTINGS flag', () => {
  it('off: no tab and the route answers "No encontrado"', async () => {
    vi.stubEnv('VITE_FEATURE_COMPANY_SETTINGS', 'false')
    setup()
    renderSettings('/team/settings')
    expect(await screen.findByText('Página no encontrada')).toBeTruthy()
    await waitFor(() => expect(screen.getAllByRole('tab').length).toBeGreaterThan(0))
    expect(screen.queryByRole('tab', { name: 'Configuración' })).toBeNull()
    expect(screen.queryByRole('heading', { name: 'Configuración de empresa' })).toBeNull()
  })

  it('on, without COMPANY_SETTINGS_READ (e.g. CASHIER): no tab', async () => {
    setup('CASHIER', ['COMPANY_READ', 'MEMBERS_READ'])
    renderSettings('/team/members')
    expect(await screen.findByRole('tab', { name: 'Usuarios' })).toBeTruthy()
    expect(screen.queryByRole('tab', { name: 'Configuración' })).toBeNull()
  })
})
