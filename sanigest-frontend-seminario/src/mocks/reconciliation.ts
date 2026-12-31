import { delay, http } from 'msw'
import { conceptLabel } from '@/features/movements/model/labels'
import type { AccountMovement, StatementLine, StatementRow } from '@/features/reconciliation/model/types'
import { apiBaseUrl } from '@/shared/config/env'
import { addDays } from '@/shared/lib/businessDate'
import { fromCents, signedCents } from '@/shared/lib/decimal'
import { mockLedger, MOCK_USER, reconciledIds } from './movements'
import { companyOf, dateParam, enumParam, fold, maskedConflict, MOCK_LATENCY_MS, NOT_FOUND, queryInt, respond } from './support'

/**
 * Simulated reconciliation (the backend's docs/bank-reconciliation.md) over the movements of mocks/movements.ts. It proposes the
 * only movement of the same amount between 30 days before and 5 after; the real server also tells them apart by reference and
 * closeness.
 */
type Line = Omit<StatementLine, 'movements' | 'suggestion'> & { key: string; movementIds: string[] }
const store = new Map<string, Line[]>()

export function resetReconciliationMock(): void {
  store.clear()
}

const invalid = (error: string) => respond(400, false, 'Error de validación', error)
const net = (items: readonly { amount: string }[]) => items.reduce((sum, i) => sum + signedCents(i.amount), 0n)

export function createReconciliationHandlers({ latencyMs = MOCK_LATENCY_MS, included = true }: { latencyMs?: number; included?: boolean } = {}) {
  const base = `${apiBaseUrl}/companies/:companyId/money-accounts/:accountId/reconciliation`
  const NOT_IN_PLAN = 'plan: La conciliación bancaria está incluida en el plan Pro'

  /** What there is in the account, or the error response. */
  async function open(request: Request, params: Record<string, unknown>) {
    await delay(latencyMs)
    const companyId = companyOf(request, params.companyId)
    if (typeof companyId !== 'number') return companyId
    const accountId = String(params.accountId)
    const { accounts, rows } = mockLedger(companyId)
    const account = accounts.find((a) => a.id === accountId)
    if (!account) return respond(404, false, NOT_FOUND, null)
    if (account.type === 'CASH') return invalid('account: Una caja no tiene estado de cuenta')
    if (!store.has(accountId)) store.set(accountId, [])
    const lines = store.get(accountId) as Line[]
    const movements: AccountMovement[] = rows.filter((m) => !m.voided && (m.account?.id === accountId || m.destinationAccount?.id === accountId))
      .map((m) => ({
        id: m.id, number: m.number, date: m.date, concept: m.concept, conceptCode: m.conceptCode, sourceNumber: m.sourceNumber, party: m.party, reference: m.reference, origin: m.origin,
        amount: m.type === 'INCOME' || m.destinationAccount?.id === accountId ? m.amount : `-${m.amount}`,
      }))
    const taken = new Set(lines.flatMap((l) => l.movementIds))
    const free = movements.filter((m) => !taken.has(m.id))
    const fits = (l: Line, m: AccountMovement) => signedCents(l.amount) === signedCents(m.amount)
      && m.date >= addDays(l.date, -30) && m.date <= addDays(l.date, 5)
    const pending = lines.filter((l) => l.movementIds.length === 0)
    const suggestionOf = (l: Line) => {
      const found = l.movementIds.length > 0 ? [] : free.filter((m) => fits(l, m))
      return found.length === 1 && pending.filter((p) => fits(p, found[0])).length === 1 ? found[0] : null
    }
    const view = (l: Line): StatementLine => ({
      id: l.id, date: l.date, description: l.description, reference: l.reference, amount: l.amount,
      movements: movements.filter((m) => l.movementIds.includes(m.id)), suggestion: suggestionOf(l),
      reconciledBy: l.reconciledBy, reconciledAt: l.reconciledAt,
    })
    const match = (l: Line, ids: string[]) => {
      Object.assign(l, { movementIds: ids, reconciledBy: MOCK_USER, reconciledAt: new Date().toISOString() })
      ids.forEach((id) => reconciledIds.add(id))
    }
    return { accountId, lines, movements, free, suggestionOf, view, match }
  }
  function periodOf(url: URL) {
    const errors: string[] = []
    const from = dateParam(url, 'from', errors)
    const to = dateParam(url, 'to', errors)
    if (!from) errors.push('from: Es obligatorio')
    if (!to) errors.push('to: Es obligatorio')
    return { errors, within: ({ date }: { date: string }) => date >= (from ?? '') && date <= (to ?? '') }
  }
  const paged = <T>(items: readonly T[], page: number, size: number) => ({
    items: items.slice(page * size, (page + 1) * size), page, size, totalElements: items.length, totalPages: Math.ceil(items.length / size),
  })

  return [
    http.get(base, async ({ params, request }) => {
      const current = await open(request, params)
      if (!('lines' in current)) return current
      const url = new URL(request.url)
      const { errors, within } = periodOf(url)
      const status = enumParam(url, 'status', ['PENDING', 'RECONCILED'], errors)
      const page = queryInt(url, 'page', 0, 10_000, 0, errors)
      const size = queryInt(url, 'size', 1, 100, 20, errors)
      if (errors.length > 0) return invalid(errors.join('; '))
      const inPeriod = current.lines.filter(within).sort((a, b) => b.date.localeCompare(a.date))
      const movements = current.movements.filter(within)
      const matching = inPeriod.filter((l) => !status || (status === 'RECONCILED') === (l.movementIds.length > 0))
      return respond(200, true, 'Conciliación obtenida', {
        ...paged(matching.map(current.view), page, size), included,
        summary: {
          lines: inPeriod.length, pendingLines: inPeriod.filter((l) => l.movementIds.length === 0).length,
          suggestedLines: inPeriod.filter((l) => current.suggestionOf(l)).length, pendingMovements: current.free.filter(within).length,
          statementNet: fromCents(net(inPeriod)), movementsNet: fromCents(net(movements)), difference: fromCents(net(inPeriod) - net(movements)),
        },
      })
    }),
    http.get(`${base}/movements`, async ({ params, request }) => {
      const current = await open(request, params)
      if (!('lines' in current)) return current
      const url = new URL(request.url)
      const { errors, within } = periodOf(url)
      const page = queryInt(url, 'page', 0, 10_000, 0, errors)
      const size = queryInt(url, 'size', 1, 100, 20, errors)
      if (errors.length > 0) return invalid(errors.join('; '))
      const text = fold(url.searchParams.get('search') ?? '')
      const found = current.free.filter((m) => within(m) && [m.number, conceptLabel(m), m.reference].some((v) => fold(v ?? '').includes(text)))
        .sort((a, b) => b.date.localeCompare(a.date))
      return respond(200, true, 'Movimientos obtenidos', paged(found, page, size))
    }),
    http.post(`${base}/statement-lines/import`, async ({ params, request }) => {
      const current = await open(request, params)
      if (!('lines' in current)) return current
      if (!included) return invalid(NOT_IN_PLAN)
      const { rows, validateOnly } = await request.json() as { rows: StatementRow[]; validateOnly?: boolean }
      const existingRows: number[] = []
      rows.forEach(({ occurrence, ...row }, i) => {
        const key = JSON.stringify([row.date, row.amount, row.reference, row.description, occurrence])
        if (current.lines.some((l) => l.key === key)) existingRows.push(i)
        else if (!validateOnly) current.lines.push({ ...row, key, id: crypto.randomUUID(), movementIds: [], reconciledBy: null, reconciledAt: null })
      })
      return respond(200, true, 'Estado de cuenta importado', { newCount: rows.length - existingRows.length, existingRows })
    }),
    http.delete(`${base}/statement-lines`, async ({ params, request }) => {
      const current = await open(request, params)
      if (!('lines' in current)) return current
      const { errors, within } = periodOf(new URL(request.url))
      if (errors.length > 0) return invalid(errors.join('; '))
      const kept = current.lines.filter((l) => l.movementIds.length > 0 || !within(l))
      store.set(current.accountId, kept)
      return respond(200, true, 'Líneas eliminadas', { count: current.lines.length - kept.length })
    }),
    http.put(`${base}/statement-lines/:lineId/movements`, async ({ params, request }) => {
      const current = await open(request, params)
      if (!('lines' in current)) return current
      if (!included) return invalid(NOT_IN_PLAN)
      const line = current.lines.find((l) => l.id === params.lineId)
      if (!line) return respond(404, false, NOT_FOUND, null)
      const { movementIds } = await request.json() as { movementIds: string[] }
      const chosen = current.movements.filter((m) => movementIds.includes(m.id))
      if (line.movementIds.length > 0 || chosen.some((m) => !current.free.includes(m))) return maskedConflict()
      if (chosen.length !== movementIds.length) return invalid('movementIds: Hay movimientos que no son de esta cuenta o están anulados')
      if (net(chosen) !== signedCents(line.amount)) return invalid('movementIds: Los movimientos deben sumar exactamente el importe de la línea')
      current.match(line, movementIds)
      return respond(200, true, 'Línea conciliada', current.view(line))
    }),
    http.delete(`${base}/statement-lines/:lineId/movements`, async ({ params, request }) => {
      const current = await open(request, params)
      if (!('lines' in current)) return current
      const line = current.lines.find((l) => l.id === params.lineId)
      if (!line) return respond(404, false, NOT_FOUND, null)
      line.movementIds.forEach((id) => reconciledIds.delete(id))
      Object.assign(line, { movementIds: [], reconciledBy: null, reconciledAt: null })
      return respond(200, true, 'Conciliación deshecha', current.view(line))
    }),
    http.post(`${base}/suggestions`, async ({ params, request }) => {
      const current = await open(request, params)
      if (!('lines' in current)) return current
      if (!included) return invalid(NOT_IN_PLAN)
      const { from, to } = await request.json() as { from: string; to: string }
      const pairs = current.lines.filter((l) => l.date >= from && l.date <= to)
        .flatMap((line) => { const movement = current.suggestionOf(line); return movement ? [{ line, movement }] : [] })
      pairs.forEach(({ line, movement }) => current.match(line, [movement.id]))
      return respond(200, true, 'Coincidencias conciliadas', { count: pairs.length })
    }),
  ]
}
