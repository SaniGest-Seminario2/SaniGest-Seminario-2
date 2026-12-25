// @vitest-environment jsdom
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest'
import { mockActorBackend, renderAt } from '@/features/team/support/renderTeam'
import { apiUrl, fail, ok, server } from '@/test/server'
import { FiscalSequencesTab } from './FiscalSequencesTab'
import type { FiscalSequences } from './types'

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
afterEach(() => server.resetHandlers())
afterAll(() => server.close())

const URL = apiUrl('/companies/1/fiscal-sequences')
const EMPTY: FiscalSequences = {
  sequences: [
    { series: 'B01', next: 5, rangeEnd: null, expiresOn: null }, { series: 'B02', next: 11, rangeEnd: 10, expiresOn: null },
    { series: 'E31', next: 1, rangeEnd: null, expiresOn: null }, { series: 'E32', next: 1, rangeEnd: null, expiresOn: null },
  ],
  electronicAvailable: true, simulatedResult: 'ACCEPTED',
}
const row = (name: RegExp) => screen.getByRole('row', { name })
const renderTab = () => renderAt('/team/receipts', '/team/receipts', <FiscalSequencesTab />)

describe('FiscalSequencesTab', () => {
  it('carga el rango autorizado y muestra el error del campo', async () => {
    mockActorBackend('OWNER', ['COMPANY_SETTINGS_READ', 'COMPANY_SETTINGS_UPDATE'])
    let current = EMPTY
    const bodies: unknown[] = []
    server.use(
      http.get(URL, () => ok(current)),
      http.put(`${URL}/E31`, async ({ request }) => {
        const body = await request.json() as { from: number; to: number }
        bodies.push(body)
        if (body.from === 1) return fail(400, 'Solicitud inválida', 'from: Debe ser mayor que el último número emitido (3)')
        current = { ...EMPTY, sequences: EMPTY.sequences.map((s) => (s.series === 'E31' ? { ...s, next: body.from, rangeEnd: body.to } : s)) }
        return ok(current)
      }),
    )
    renderTab()
    expect(await screen.findByText('Agotado')).toBeTruthy()
    expect(within(row(/E31/)).getByText('Falta cargar el rango')).toBeTruthy()

    await userEvent.click(within(row(/E31/)).getByRole('button', { name: 'Cargar rango' }))
    const dialog = screen.getByRole('dialog', { name: /Rango E31/ })
    await userEvent.type(within(dialog).getByLabelText(/Hasta/), '500')
    await userEvent.click(within(dialog).getByRole('button', { name: 'Guardar rango' }))
    expect(await within(dialog).findByText('Debe ser mayor que el último número emitido (3)')).toBeTruthy()

    await userEvent.clear(within(dialog).getByLabelText(/Desde/))
    await userEvent.type(within(dialog).getByLabelText(/Desde/), '4')
    await userEvent.click(within(dialog).getByRole('button', { name: 'Guardar rango' }))
    await waitFor(() => expect(within(row(/E31/)).getByText('497')).toBeTruthy())
    expect(bodies.at(-1)).toEqual({ from: 4, to: 500 })
  })

  it('sin proveedor electrónico solo muestra las series tradicionales, y sin permiso no edita', async () => {
    mockActorBackend('ACCOUNTANT', ['COMPANY_SETTINGS_READ'])
    server.use(http.get(URL, () => ok({ ...EMPTY, electronicAvailable: false, simulatedResult: null })))
    renderTab()
    expect(await screen.findByText(/B01/)).toBeTruthy()
    expect(screen.queryByText(/E31/)).toBeNull()
    expect(screen.queryByText('DGII simulada')).toBeNull()
    expect(screen.queryByRole('button', { name: 'Cargar rango' })).toBeNull()
  })
})
