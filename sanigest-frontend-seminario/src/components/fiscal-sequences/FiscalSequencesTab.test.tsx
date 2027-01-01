// @vitest-environment jsdom
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest'
import { mockActorBackend, renderAt } from '@/test/renderTeam'
import { apiUrl, fail, ok, server } from '@/test/server'
import { FiscalSequencesTab } from './FiscalSequencesTab'
import type { FiscalSequences } from '@/types/fiscalSequences'

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
afterEach(() => server.resetHandlers())
afterAll(() => server.close())

const URL = apiUrl('/companies/1/fiscal-sequences')
const EMPTY: FiscalSequences = {
  sequences: [
    { series: 'B01', next: 5, rangeEnd: null, expiresOn: null }, { series: 'B02', next: 11, rangeEnd: 10, expiresOn: null },
    { series: 'E31', next: 1, rangeEnd: null, expiresOn: null }, { series: 'E32', next: 1, rangeEnd: null, expiresOn: null },
  ],
  electronicAvailable: true, simulatedResult: 'ACCEPTED', voids: [],
}
const getRow = (name: RegExp) => screen.getByRole('row', { name })
const renderTab = () => renderAt('/team/receipts', '/team/receipts', <FiscalSequencesTab />)

describe('FiscalSequencesTab', () => {
  it('loads the authorized range and shows the field error', async () => {
    mockActorBackend('OWNER', ['COMPANY_SETTINGS_READ', 'COMPANY_SETTINGS_UPDATE'])
    let current = EMPTY
    const bodies: unknown[] = []
    server.use(
      http.get(URL, () => ok(current)),
      http.put(`${URL}/E31`, async ({ request }) => {
        const body = await request.json() as { from: number; to: number }
        bodies.push(body)
        if (body.from === 1) return fail(400, 'Solicitud inválida', 'from: Debe ser mayor que el último número emitido (3)')
        current = { ...EMPTY, sequences: EMPTY.sequences.map((sequence) => (sequence.series === 'E31' ? { ...sequence, next: body.from, rangeEnd: body.to } : sequence)) }
        return ok(current)
      }),
    )
    renderTab()
    expect(await screen.findByText('Agotado')).toBeTruthy()
    expect(within(getRow(/E31/)).getByText('Falta cargar el rango')).toBeTruthy()

    await userEvent.click(within(getRow(/E31/)).getByRole('button', { name: 'Cargar rango' }))
    const dialog = screen.getByRole('dialog', { name: /Rango E31/ })
    await userEvent.type(within(dialog).getByLabelText(/Hasta/), '500')
    await userEvent.click(within(dialog).getByRole('button', { name: 'Guardar rango' }))
    expect(await within(dialog).findByText('Debe ser mayor que el último número emitido (3)')).toBeTruthy()

    await userEvent.clear(within(dialog).getByLabelText(/Desde/))
    await userEvent.type(within(dialog).getByLabelText(/Desde/), '4')
    await userEvent.click(within(dialog).getByRole('button', { name: 'Guardar rango' }))
    await waitFor(() => expect(within(getRow(/E31/)).getByText('497')).toBeTruthy())
    expect(bodies.at(-1)).toEqual({ from: 4, to: 500 })
  })

  it('voids the unused numbers and resends the voiding the DGII rejected', async () => {
    mockActorBackend('OWNER', ['COMPANY_SETTINGS_READ', 'COMPANY_SETTINGS_UPDATE'])
    let current: FiscalSequences = { ...EMPTY, sequences: EMPTY.sequences.map((sequence) => (sequence.series === 'E31' ? { ...sequence, next: 4, rangeEnd: 50 } : sequence)) }
    const bodies: unknown[] = []
    const range = { id: 'v1', series: 'E31', from: 41, to: 50, reason: 'No se usarán', createdBy: 'Ana', createdAt: '2026-12-25T15:00:00Z', dgiiType: null } as const
    server.use(
      http.get(URL, () => ok(current)),
      http.post(`${URL}/E31/voids`, async ({ request }) => {
        bodies.push(await request.json())
        current = {
          ...current, sequences: current.sequences.map((sequence) => (sequence.series === 'E31' ? { ...sequence, rangeEnd: 40 } : sequence)),
          voids: [{ ...range, status: 'REJECTED', message: 'Rango no autorizado' }],
        }
        return ok(current)
      }),
      http.post(`${URL}/voids/v1/resend`, () => {
        current = { ...current, voids: [{ ...range, status: 'ACCEPTED', message: null }] }
        return ok(current)
      }),
    )
    renderTab()
    await screen.findByText(/E31/)
    // Without a range or used up there is nothing to void.
    expect(screen.getAllByRole('button', { name: 'Anular sin usar' })).toHaveLength(1)
    await userEvent.click(within(getRow(/E31/)).getByRole('button', { name: 'Anular sin usar' }))
    const dialog = within(screen.getByRole('dialog', { name: /Anular números E31/ }))
    expect((dialog.getByLabelText(/Desde/) as HTMLInputElement).value).toBe('4')
    await userEvent.clear(dialog.getByLabelText(/Desde/))
    await userEvent.type(dialog.getByLabelText(/Desde/), '41')
    await userEvent.type(dialog.getByLabelText(/Motivo/), 'No se usarán')
    await userEvent.click(dialog.getByRole('button', { name: 'Anular números' }))
    expect(await screen.findByText('Rechazada: Rango no autorizado')).toBeTruthy()
    expect(bodies).toEqual([{ from: 41, to: 50, reason: 'No se usarán' }])
    await userEvent.click(screen.getByRole('button', { name: 'Reenviar' }))
    expect(await screen.findByText('Aceptada')).toBeTruthy()
    expect(screen.queryByRole('button', { name: 'Reenviar' })).toBeNull()
  })

  it('in a traditional series it asks for the DGII voiding type', async () => {
    mockActorBackend('OWNER', ['COMPANY_SETTINGS_READ', 'COMPANY_SETTINGS_UPDATE'])
    const bodies: unknown[] = []
    const sequences = EMPTY.sequences.map((sequence) => (sequence.series === 'B01' ? { ...sequence, next: 4, rangeEnd: 50 } : sequence))
    server.use(
      http.get(URL, () => ok({ ...EMPTY, sequences })),
      http.post(`${URL}/B01/voids`, async ({ request }) => {
        bodies.push(await request.json())
        return ok({ ...EMPTY, sequences })
      }),
    )
    renderTab()
    await screen.findByText(/B01/)
    await userEvent.click(within(getRow(/B01/)).getByRole('button', { name: 'Anular sin usar' }))
    const dialog = within(screen.getByRole('dialog', { name: /Anular números B01/ }))
    await userEvent.type(dialog.getByLabelText(/Motivo/), 'Robo')
    await userEvent.selectOptions(dialog.getByLabelText(/Tipo de anulación/), '10')
    await userEvent.click(dialog.getByRole('button', { name: 'Anular números' }))
    await waitFor(() => expect(bodies).toEqual([{ from: 4, to: 50, reason: 'Robo', dgiiType: '10' }]))
  })

  it('without an electronic provider it only shows the traditional series, and without permission it does not edit', async () => {
    mockActorBackend('ACCOUNTANT', ['COMPANY_SETTINGS_READ'])
    server.use(http.get(URL, () => ok({ ...EMPTY, electronicAvailable: false, simulatedResult: null })))
    renderTab()
    expect(await screen.findByText(/B01/)).toBeTruthy()
    expect(screen.queryByText(/E31/)).toBeNull()
    expect(screen.queryByText(/Ambiente de pruebas/)).toBeNull()
    expect(screen.queryByRole('button', { name: 'Cargar rango' })).toBeNull()
  })
})
