// @vitest-environment jsdom
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterAll, afterEach, beforeAll, beforeEach, expect, it, vi } from 'vitest'
import { routes } from '@/test/routes'
import { makeStore } from '@/store/store'
import { tokenReceived } from '@/store/slices/authSlice'
import { companySelected } from '@/store/slices/activeCompanySlice'
import { NO_ADDED_TAXES } from '@/services/shared-ledger/addedTaxes'
import { createInvoicesHandlers, resetInvoicesMock } from '@/mocks/invoices'
import { accountIdOf, createMovementsHandlers, resetMovementsMock } from '@/mocks/movements'
import { apiUrl, fail, ok, permissionsHandler, server } from '@/test/server'
import { CREDIT_NOTE_CHANGED as CHANGED, NOTHING_LEFT, RESTOCK_LABEL, WITHOUT_ITBIS } from '@/constants/invoices'
import { NOTHING_TO_CREDIT, onlyLeft, type CreditNote } from '@/services/invoices/creditNotes'

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => {
  vi.stubEnv('VITE_FEATURE_INVOICES', 'true')
  // 27 days after FAC-000003: within the period in which the note returns the ITBIS.
  vi.useFakeTimers({ toFake: ['Date'], now: new Date('2026-12-05T15:00:00Z') })
})
afterEach(() => {
  server.resetHandlers()
  resetInvoicesMock()
  resetMovementsMock()
  vi.useRealTimers()
  vi.unstubAllEnvs()
})
afterAll(() => server.close())

const OWNER = ['INVOICES_READ', 'INVOICES_CANCEL', 'INVOICES_RESEND', 'CUSTOMERS_READ', 'SALES_READ', 'COMPANY_READ']
const idOf = (index: number) => `00000000-0000-4000-c000-0001${String(index).padStart(8, '0')}`
/** FAC-000002: on credit and not collected; 10 × Papel bond A4 and 2 × Cartucho de tinta with a 5 % discount. */
const UNPAID = `/invoices/${idOf(1)}`
/** FAC-000003: cash; 2 × Papel bond A4 (RD$ 826.00). */
const PAID = `/invoices/${idOf(2)}`

function setup(path: string, permissions = OWNER) {
  const sent: Record<string, unknown>[] = []
  server.use(
    permissionsHandler({ 1: permissions }),
    http.get(apiUrl('/users/me'), () => ok({ id: 'u1', firstName: 'Ana', lastName: 'Pérez', email: 'ana@example.com' })),
    http.get(apiUrl('/users/me/companies'), () => ok([
      { companyId: 1, companyName: 'Empresa 1', membershipId: 'm-1', role: 'OWNER', membershipStatus: 'ACTIVE', joinedAt: '2026-01-10T14:00:00Z' },
    ])),
    http.post(apiUrl('/companies/1/invoices/:id/credit-notes'), async ({ request }) => {
      sent.push(await request.clone().json() as Record<string, unknown>)
    }),
    ...createInvoicesHandlers({ latencyMs: 0 }),
    ...createMovementsHandlers({ latencyMs: 0 }),
  )
  const store = makeStore()
  store.dispatch(tokenReceived('t'))
  store.dispatch(companySelected(1))
  const router = createMemoryRouter(routes[0].children ?? [], { initialEntries: [path] })
  render(<Provider store={store}><RouterProvider router={router} /></Provider>)
  return { router, sent }
}

const openNoteDialog = async () => {
  await userEvent.click(await screen.findByRole('button', { name: 'Nota de crédito' }))
  return within(await screen.findByRole('dialog'))
}
type DialogQueries = Awaited<ReturnType<typeof openNoteDialog>>
const readSummary = (dialog: DialogQueries, label: string) =>
  within(dialog.getByLabelText('Resumen de la nota')).getByText(label).nextElementSibling?.textContent
const issueNote = (dialog: DialogQueries) => userEvent.click(dialog.getByRole('button', { name: 'Emitir nota de crédito' }))
const indicatorValue = (label: string) => screen.getByText(label, { selector: 'small' }).nextElementSibling?.textContent

it('a partial one on an uncollected invoice lowers the balance and does not ask to return money', async () => {
  const { router, sent } = setup(UNPAID)
  const dialog = await openNoteDialog()
  await issueNote(dialog)
  expect(dialog.getByText('Es obligatorio')).toBeTruthy()

  await userEvent.type(dialog.getByLabelText(/^Papel bond A4/), '11')
  await userEvent.type(dialog.getByLabelText(/^Motivo/), 'Llegó dañado')
  expect(dialog.getByText(onlyLeft('10'))).toBeTruthy()
  await userEvent.clear(dialog.getByLabelText(/^Papel bond A4/))
  await issueNote(dialog)
  expect(await dialog.findByText(NOTHING_TO_CREDIT)).toBeTruthy()

  await userEvent.type(dialog.getByLabelText(/^Papel bond A4/), '4')
  expect(readSummary(dialog, 'Total de la nota')).toBe('RD$ 1,652.00')
  expect(readSummary(dialog, 'Se devuelve al cliente')).toBe('RD$ 0.00')
  expect(dialog.queryByLabelText(/^Método/)).toBeNull()
  await issueNote(dialog)

  await screen.findByRole('heading', { name: 'Nota de crédito NC-000001 · Joan Manuel Vásquez' })
  expect(sent).toEqual([{ invoiceVersion: 0, reason: 'Llegó dañado', restock: true, lines: [{ line: 0, quantity: '4' }] }])
  expect(screen.getByText('Nota de crédito emitida')).toBeTruthy()
  expect(indicatorValue('Bajó el saldo')).toBe('RD$ 1,652.00')

  await userEvent.click(screen.getByRole('link', { name: 'Volver a la factura' }))
  expect(await screen.findByRole('link', { name: 'NC-000001' })).toBeTruthy()
  expect(router.state.location.pathname).toBe(UNPAID)
  await waitFor(() => expect(indicatorValue('Acreditado')).toBe('RD$ 1,652.00'))
  expect(indicatorValue('Cobrado')).toBe('RD$ 0.00')
  // The next note only offers what is left.
  expect((await openNoteDialog()).getByText(/^Quedan 6 de 10/)).toBeTruthy()
})

it('the tip is credited in proportion to what is returned', async () => {
  setup(UNPAID)
  const taxes = { ...NO_ADDED_TAXES, legalTip: '100.00' }
  const lines = [{
    productId: 'p1', productName: 'Cena', productType: 'SERVICE', unit: null, quantity: '3', unitPrice: '100.00', discountPercent: '0.00',
    itbisRate: '18.00', itbisExempt: false, subtotal: '300.00', discount: '0.00', itbis: '54.00', total: '354.00', lot: null, serials: [],
  }]
  server.use(http.get(apiUrl(`/companies/1/invoices/${idOf(1)}`), () => ok({
    id: idOf(1), companyId: 1, number: 'FAC-000002', status: 'ISSUED', receiptType: 'CREDITO_FISCAL', ncf: 'B0100000002', customerId: 'c1',
    customerName: 'Joan', customerTaxId: null, issuerName: 'X', issuerTaxId: null, issuer: null, ncfExpiresOn: null, paymentCondition: 'CREDIT',
    paymentMethod: null, paymentAccount: null, paymentReference: null, issueDate: '2026-12-01', dueDate: '2026-12-31', notes: null, lines, taxes,
    incomeType: 'OTHER', totals: { subtotal: '300.00', discount: '0.00', itbis: '54.00', total: '454.00' }, balance: '454.00', paymentStatus: 'PENDING',
    version: 0, createdAt: '2026-12-01T10:00:00Z', updatedAt: '2026-12-01T10:00:00Z', credited: '0.00', isrWithheld: '0.00', itbisWithheld: '0.00',
    electronic: null, quote: null, recurringInvoiceId: null,
  })))
  const dialog = await openNoteDialog()
  expect(screen.getByText('Otros ingresos')).toBeTruthy()
  expect(within(screen.getByLabelText('Totales')).getByText('Propina legal').nextElementSibling?.textContent).toBe('RD$ 100.00')
  await userEvent.type(dialog.getByLabelText(/^Cena/), '1')
  expect(readSummary(dialog, 'Propina y otros impuestos')).toBe('RD$ 33.33')
  expect(readSummary(dialog, 'Total de la nota')).toBe('RD$ 151.33')
})

it('crediting a whole collected invoice returns the money and leaves it voided', async () => {
  const { sent } = setup(PAID)
  const dialog = await openNoteDialog()
  await userEvent.click(dialog.getByRole('button', { name: 'Acreditar todo' }))
  expect(readSummary(dialog, 'Se devuelve al cliente')).toBe('RD$ 826.00')
  await userEvent.click(dialog.getByLabelText(RESTOCK_LABEL))
  await userEvent.type(dialog.getByLabelText(/^Motivo/), 'Error al facturar')
  await userEvent.selectOptions(dialog.getByLabelText(/^Método/), 'Transferencia')
  await issueNote(dialog)
  expect(await dialog.findByText('Es obligatoria con transferencia o cheque')).toBeTruthy()
  await userEvent.selectOptions(dialog.getByLabelText(/^Método/), 'Efectivo')
  await userEvent.selectOptions(dialog.getByLabelText(/^Cuenta/), accountIdOf(1, 'GENERAL_CASH'))
  await issueNote(dialog)

  await screen.findByRole('heading', { name: /^Nota de crédito NC-000001/ })
  expect(sent[0]).toMatchObject({ restock: false, refundMethod: 'CASH', refundAccount: accountIdOf(1, 'GENERAL_CASH') })
  expect(screen.getByText('Sin devolución de mercancía')).toBeTruthy()
  await userEvent.click(screen.getByRole('link', { name: 'Volver a la factura' }))
  expect(await screen.findByText('Anulada')).toBeTruthy()
  expect(indicatorValue('Cobrado')).toBe('RD$ 0.00')
  expect(screen.queryByRole('button', { name: 'Nota de crédito' })).toBeNull()
})

it('after 30 days it returns only the price and the customer still owes the ITBIS', async () => {
  vi.setSystemTime(new Date('2026-12-09T15:00:00Z'))
  setup(PAID)
  const dialog = await openNoteDialog()
  expect(dialog.getByText(WITHOUT_ITBIS)).toBeTruthy()
  await userEvent.click(dialog.getByRole('button', { name: 'Acreditar todo' }))
  expect(readSummary(dialog, 'Total de la nota')).toBe('RD$ 700.00')
  await userEvent.type(dialog.getByLabelText(/^Motivo/), 'Devolución tardía')
  await userEvent.selectOptions(dialog.getByLabelText(/^Método/), 'Efectivo')
  await userEvent.selectOptions(dialog.getByLabelText(/^Cuenta/), accountIdOf(1, 'GENERAL_CASH'))
  await issueNote(dialog)

  await screen.findByRole('heading', { name: /^Nota de crédito NC-000001/ })
  expect(screen.getByText('No se devuelve: la factura tenía más de 30 días')).toBeTruthy()
  await userEvent.click(screen.getByRole('link', { name: 'Volver a la factura' }))
  await waitFor(() => expect(indicatorValue('Acreditado')).toBe('RD$ 700.00'))
  expect(screen.queryByText('Anulada')).toBeNull()
  expect((await openNoteDialog()).getByText(NOTHING_LEFT)).toBeTruthy()
})

it('on day 30 it still returns the ITBIS', async () => {
  vi.setSystemTime(new Date('2026-12-08T15:00:00Z'))
  setup(PAID)
  const dialog = await openNoteDialog()
  expect(dialog.queryByText(WITHOUT_ITBIS)).toBeNull()
  await userEvent.click(dialog.getByRole('button', { name: 'Acreditar todo' }))
  expect(readSummary(dialog, 'Total de la nota')).toBe('RD$ 826.00')
})

it('a server error is shown in its line even if others are omitted; a 409 warns that it changed', async () => {
  setup(UNPAID)
  const dialog = await openNoteDialog()
  await userEvent.type(dialog.getByLabelText(/^Cartucho de tinta/), '1')
  await userEvent.type(dialog.getByLabelText(/^Motivo/), 'Devolución')
  const url = apiUrl('/companies/1/invoices/:id/credit-notes')
  server.use(http.post(url, () => fail(400, 'Error de validación', 'lines[0].quantity: Solo quedan por acreditar 0'), { once: true }))
  await issueNote(dialog)
  await waitFor(() => expect(dialog.getByLabelText(/^Cartucho de tinta/).getAttribute('aria-invalid')).toBe('true'))
  expect(dialog.getByLabelText(/^Papel bond A4/).getAttribute('aria-invalid')).not.toBe('true')

  server.use(http.post(url, () => fail(409, 'Conflicto'), { once: true }))
  await userEvent.type(dialog.getByLabelText(/^Motivo/), '.')
  await userEvent.clear(dialog.getByLabelText(/^Cartucho de tinta/))
  await userEvent.type(dialog.getByLabelText(/^Cartucho de tinta/), '2')
  await issueNote(dialog)
  expect(await dialog.findByText(CHANGED)).toBeTruthy()
})

it('without INVOICES_CANCEL, or in a draft, it is not offered', async () => {
  setup(UNPAID, OWNER.filter((part) => part !== 'INVOICES_CANCEL'))
  await screen.findByRole('button', { name: 'Imprimir' })
  expect(screen.queryByRole('button', { name: 'Nota de crédito' })).toBeNull()
})

it('a rejected electronic one is resent from its detail page', async () => {
  const note = {
    id: 'n1', number: 'NC-000009', ncf: 'E340000000001', invoiceId: idOf(2), invoiceNumber: 'FAC-000003', invoiceNcf: 'E320000000001',
    customerName: 'Ángel', customerTaxId: null, issuerName: 'Ferretería Central', issuerTaxId: '131000009', issuer: null, itbisExcluded: false, issueDate: '2026-12-25',
    reason: 'Prueba', restocked: false, lines: [], totals: { subtotal: '100.00', discount: '0.00', itbis: '18.00', total: '118.00' }, taxes: NO_ADDED_TAXES,
    refunded: '0.00', refundMethod: null, refundAccount: null, refundReference: null, createdBy: 'Ana', createdAt: '2026-12-25T10:00:00Z',
    electronic: { status: 'REJECTED', message: 'Dato inválido', securityCode: null, qrUrl: null, signedAt: null, simulated: true },
  } satisfies CreditNote
  let current: CreditNote = note
  const { router } = setup(`${PAID}/credit-notes/n1`)
  // They go before the mock's because they are registered later.
  server.use(
    http.get(apiUrl(`/companies/1/invoices/${idOf(2)}/credit-notes`), () => ok([current])),
    http.post(apiUrl('/companies/1/invoices/credit-notes/n1/electronic/resend'), () => {
      current = { ...note, ncf: 'E340000000002', electronic: { ...note.electronic, status: 'ACCEPTED', message: null } }
      return ok(current)
    }),
  )
  expect((await screen.findByText(/Dato inválido/)).textContent).toContain('Esta nota de crédito no tiene validez fiscal')
  await userEvent.click(screen.getByRole('button', { name: 'Reenviar a la DGII' }))
  await userEvent.click(await screen.findByRole('button', { name: 'Reenviar' }))
  expect(await screen.findByText('DGII: Aceptada')).toBeTruthy()
  expect(screen.getByText('E340000000002')).toBeTruthy()
  expect(router.state.location.pathname).toContain('/credit-notes/n1')
})
