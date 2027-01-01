// @vitest-environment jsdom
import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { afterAll, afterEach, beforeAll, expect, it, vi } from 'vitest'
import { mockActorBackend, renderAt } from '@/test/renderTeam'
import { apiUrl, ok, server } from '@/test/server'
import { useGetInvoiceQuery } from '@/apis/invoices/invoicesApi'
import { ElectronicSection } from './ElectronicSection'
import type { InvoiceDetail } from '@/types/invoices'

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
afterEach(() => {
  server.resetHandlers()
  vi.unstubAllEnvs()
})
afterAll(() => server.close())

const REJECTED = {
  id: 'f1', companyId: 1, ncf: 'E310000000001', customerId: 'c1',
  electronic: { status: 'REJECTED', message: 'RNC inactivo', securityCode: 'ABC123', qrUrl: 'https://x.invalid', signedAt: null, simulated: true },
} as unknown as InvoiceDetail
const ACCEPTED = { ...REJECTED, ncf: 'E310000000002', electronic: { ...REJECTED.electronic!, status: 'ACCEPTED', message: null } } as InvoiceDetail

function ElectronicSectionPage() {
  const { data } = useGetInvoiceQuery({ companyId: 1, id: 'f1' })
  return data?.electronic ? <ElectronicSection invoice={data} electronic={data.electronic} canResend /> : null
}

it('a rejected one explains the reason, does not show the stamp and is resent', async () => {
  vi.stubEnv('VITE_FEATURE_CUSTOMERS', 'true')
  mockActorBackend('OWNER', ['INVOICES_READ', 'CUSTOMERS_UPDATE'])
  let current = REJECTED
  server.use(
    http.get(apiUrl('/companies/1/invoices/f1'), () => ok(current)),
    http.post(apiUrl('/companies/1/invoices/f1/electronic/resend'), () => { current = ACCEPTED; return ok(current) }),
  )
  renderAt('/x', '/x', <ElectronicSectionPage />)
  expect((await screen.findByRole('alert')).textContent).toContain('RNC inactivo')
  expect(screen.getByText('Factura de prueba, sin validez fiscal')).toBeTruthy()
  expect(screen.queryByText('Código de seguridad')).toBeNull()
  expect((await screen.findByRole('link', { name: 'Corregir cliente' })).getAttribute('href')).toBe('/customers/c1/edit')

  await userEvent.click(screen.getByRole('button', { name: 'Reenviar a la DGII' }))
  await userEvent.click(await screen.findByRole('button', { name: 'Reenviar' }))
  await waitFor(() => expect(screen.getByText('DGII: Aceptada')).toBeTruthy())
  expect(screen.getByText('ABC123')).toBeTruthy()
  expect(screen.queryByRole('button', { name: 'Reenviar a la DGII' })).toBeNull()
})
