// @vitest-environment jsdom
import { cleanup, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { afterAll, afterEach, beforeAll, expect, it } from 'vitest'
import { ANA, createMember, createPage, LUIS, ME, mockActorBackend, renderAt } from '@/test/renderTeam'
import { apiUrl, fail, ok, server } from '@/test/server'
import type { AuditLogEntry } from '@/types/audit'
import { AuditTab } from './AuditTab'

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
afterEach(() => { cleanup(); server.resetHandlers() })
afterAll(() => server.close())

const INVOICE_ID = '44444444-dddd-4ddd-8ddd-444444444444'
const ENTRY: AuditLogEntry = {
  id: 'e1', occurredAt: '2026-12-23T15:04:00Z', actorUserId: ANA, actorName: 'Ana Mota', action: 'UPDATED', documentType: 'SALES_INVOICE',
  documentId: INVOICE_ID, documentNumber: 'FAC-000012', targetUserId: null, targetName: null, reason: null, omittedChanges: 0,
  changes: [
    { field: 'subtotal', before: '50000.00', after: '45000.00' }, { field: 'total', before: '50000.00', after: '45000.00' },
    { field: 'notes', before: null, after: 'Precio especial' }, { field: 'lines.p1', before: 'Laptop | 1 x 50000.00', after: 'Laptop | 1 x 45000.00' },
  ],
}
const SYSTEM_ENTRY: AuditLogEntry = {
  ...ENTRY, id: 'e2', actorUserId: null, actorName: null, action: 'MEMBER_ROLE_CHANGED', documentType: 'MEMBERSHIP', documentId: '7', documentNumber: null,
  targetUserId: LUIS, targetName: 'Luis Peña', changes: [{ field: 'role', before: 'CASHIER', after: 'SELLER' }],
}

function setup({ entries = [ENTRY, SYSTEM_ENTRY], path = '/team/audit', totalPages = 1 } = {}) {
  const queries: Record<string, string>[] = []
  mockActorBackend('ADMIN', ['AUDIT_READ', 'MEMBERS_READ'])
  server.use(
    http.get(apiUrl('/companies/1/audit'), ({ request }) => {
      queries.push(Object.fromEntries(new URL(request.url).searchParams))
      return ok({ items: entries, page: 0, size: 50, totalElements: entries.length, totalPages })
    }),
    http.get(apiUrl('/companies/1/members'), ({ request }) => ok(createPage(new URL(request.url).searchParams.get('status') === 'INACTIVE'
      ? [{ ...createMember(LUIS, 'CASHIER', 'INACTIVE'), firstName: 'Luis', lastName: 'Peña' }]
      : [createMember(ME, 'ADMIN'), { ...createMember(ANA, 'BILLER'), firstName: 'Ana', lastName: 'Mota' }]))),
  )
  return { queries, ...renderAt(path, '/team/audit', <AuditTab />) }
}

it('says who did what, when, and what changed', async () => {
  const { queries } = setup()
  const row = (await screen.findByRole('link', { name: 'FAC-000012' })).closest('tr') as HTMLElement
  expect(row.textContent).toContain('23/12/2026 11:04')
  expect(row.textContent).toContain('Ana Mota')
  expect(row.textContent).toContain('Factura')
  expect(row.textContent).toContain('Total: RD$ 50,000.00 → RD$ 45,000.00')
  expect(row.textContent).toContain('y 1 cambio más')
  expect(within(row).getByRole('link').getAttribute('href')).toBe(`/invoices/${INVOICE_ID}`)
  const second = screen.getByText('SaniGest (automático)').closest('tr') as HTMLElement
  expect(second.textContent).toContain('Luis Peña')
  expect(second.textContent).toContain('Rol: Cajero → Vendedor de mostrador')
  // Without days, the server decides the period.
  expect(queries).toEqual([{ page: '0', size: '10' }])
})

it('the detail has every value, before and after', async () => {
  setup({ entries: [{ ...ENTRY, reason: 'Lo pidió el cliente', omittedChanges: 3 }] })
  await userEvent.click(await screen.findByRole('button', { name: 'Ver detalle' }))
  const dialog = screen.getByRole('dialog', { name: 'Cambio' })
  const rows = within(within(dialog).getByRole('table')).getAllByRole('row').map((row) => [...row.children].map((cell) => cell.textContent))
  expect(rows).toEqual([
    ['Dato', 'Antes', 'Después'],
    ['Subtotal', 'RD$ 50,000.00', 'RD$ 45,000.00'],
    ['Total', 'RD$ 50,000.00', 'RD$ 45,000.00'],
    ['Observaciones', '—', 'Precio especial'],
    ['Línea: Laptop', '1 × RD$ 50,000.00', '1 × RD$ 45,000.00'],
  ])
  expect(dialog.textContent).toContain('Lo pidió el cliente')
  expect(dialog.textContent).toContain('Hubo 3 cambios más que no se guardaron')
})

it('what is private says that it changed, and a new record how much it has', async () => {
  setup({
    entries: [
      { ...ENTRY, documentType: 'CUSTOMER', documentNumber: 'Colmado Sol', changes: [{ field: 'email', before: null, after: null }] },
      { ...ENTRY, id: 'e3', action: 'CREATED', changes: ENTRY.changes.map((change) => ({ ...change, before: null })) },
    ],
  })
  const row = (await screen.findByRole('link', { name: 'Colmado Sol' })).closest('tr') as HTMLElement
  expect(within(row).getByRole('list').textContent).toBe('Correo')
  expect(screen.getByText('4 datos')).toBeTruthy()
  await userEvent.click(within(row).getByRole('button', { name: 'Ver detalle' }))
  expect(within(screen.getByRole('dialog')).getAllByText('Por privacidad, no se muestra')).toHaveLength(2)
})

it('filters by person, record, action and days, in the URL, and offers who already left', async () => {
  const { queries, router } = setup({ path: '/team/audit?page=1' })
  await screen.findByRole('option', { name: 'Luis Peña' })
  await userEvent.selectOptions(screen.getByRole('combobox', { name: 'Persona' }), 'Luis Peña')
  await userEvent.selectOptions(screen.getByRole('combobox', { name: 'Registro' }), 'Factura')
  await userEvent.selectOptions(screen.getByRole('combobox', { name: 'Acción' }), 'Emisión')
  await userEvent.type(screen.getByLabelText('Desde'), '2026-12-01')
  await waitFor(() => expect(queries.at(-1)).toEqual({
    page: '0', size: '10', from: '2026-12-01', actorUserId: LUIS, documentType: 'SALES_INVOICE', action: 'ISSUED',
  }))
  expect(router.state.location.search).toBe(`?person=${LUIS}&type=SALES_INVOICE&action=ISSUED&from=2026-12-01`)
})

it('does not ask the server for a period it would reject', async () => {
  const { queries } = setup({ path: '/team/audit?from=2024-01-01&to=2026-01-01' })
  expect(await screen.findByText('El período no puede superar 366 días.')).toBeTruthy()
  expect(queries).toEqual([])
})

it('tells an empty log from filters without results, and an error can be retried', async () => {
  setup({ entries: [] })
  expect(await screen.findByText('No hay actividad registrada en los últimos 12 meses.')).toBeTruthy()
  cleanup()
  setup({ entries: [], path: '/team/audit?type=QUOTE' })
  expect(await screen.findByText('No hay actividad con esos filtros.')).toBeTruthy()
  cleanup()
  setup()
  server.use(http.get(apiUrl('/companies/1/audit'), () => fail(503), { once: true }))
  await userEvent.click(await screen.findByRole('button', { name: 'Reintentar' }))
  expect(await screen.findByRole('link', { name: 'FAC-000012' })).toBeTruthy()
})
