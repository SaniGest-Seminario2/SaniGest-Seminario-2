import { delay, http } from 'msw'
import { conceptLabel } from '@/services/movements/labels'
import type { AccountMovement, StatementLine, StatementRow } from '@/types/reconciliation'
import { apiBaseUrl } from '@/shared/config/env'
import { addDays } from '@/shared/lib/businessDate'
import { fromCents, signedCents } from '@/shared/lib/decimal'
import { mockLedger, MOCK_USER, reconciledIds } from './movements'
import { companyOf, dateParam, enumParam, normalizeText, maskedConflict, MOCK_LATENCY_MS, NOT_FOUND, queryInt, respondWith } from './mockSupport'

/**
 * Simulated reconciliation (the backend's docs/bank-reconciliation.md) over the movements of mocks/movements.ts. It proposes the
 * only movement of the same amount between 30 days before and 5 after; the real server also tells them apart by reference and
 * closeness.
 */
type StoredLine = Omit<StatementLine, 'movements' | 'suggestion'> & { key: string; movementIds: string[] }
const store = new Map<string, StoredLine[]>()

export function resetReconciliationMock(): void {
  store.clear()
}

const invalidResponse = (error: string) => respondWith(400, false, 'Error de validación', error)
const netCents = (items: readonly { amount: string }[]) => items.reduce((sum, item) => sum + signedCents(item.amount), 0n)

export function createReconciliationHandlers({ latencyMs = MOCK_LATENCY_MS, included = true }: { latencyMs?: number; included?: boolean } = {}) {
  const base = `${apiBaseUrl}/companies/:companyId/money-accounts/:accountId/reconciliation`
  const NOT_IN_PLAN = 'plan: La conciliación bancaria está incluida en el plan Pro'

  /** What there is in the account, or the error response. */
  async function openStatement(request: Request, params: Record<string, unknown>) {
    await delay(latencyMs)
    const companyId = companyOf(request, params.companyId)
    if (typeof companyId !== 'number') return companyId
    const accountId = String(params.accountId)
    const { accounts, rows } = mockLedger(companyId)
    const account = accounts.find((account) => account.id === accountId)
    if (!account) return respondWith(404, false, NOT_FOUND, null)
    if (account.type === 'CASH') return invalidResponse('account: Una caja no tiene estado de cuenta')
    if (!store.has(accountId)) store.set(accountId, [])
    const lines = store.get(accountId) as StoredLine[]
    const movements: AccountMovement[] = rows.filter((row) => !row.voided && (row.account?.id === accountId || row.destinationAccount?.id === accountId))
      .map((row) => ({
        id: row.id, number: row.number, date: row.date, concept: row.concept, conceptCode: row.conceptCode, sourceNumber: row.sourceNumber, party: row.party, reference: row.reference, origin: row.origin,
        amount: row.type === 'INCOME' || row.destinationAccount?.id === accountId ? row.amount : `-${row.amount}`,
      }))
    const taken = new Set(lines.flatMap((line) => line.movementIds))
    const free = movements.filter((movement) => !taken.has(movement.id))
    const fitsLine = (line: StoredLine, accountMovement: AccountMovement) => signedCents(line.amount) === signedCents(accountMovement.amount)
      && accountMovement.date >= addDays(line.date, -30) && accountMovement.date <= addDays(line.date, 5)
    const pending = lines.filter((line) => line.movementIds.length === 0)
    const suggestionOf = (line: StoredLine) => {
      const found = line.movementIds.length > 0 ? [] : free.filter((movement) => fitsLine(line, movement))
      return found.length === 1 && pending.filter((part) => fitsLine(part, found[0])).length === 1 ? found[0] : null
    }
    const toStatementLine = (line: StoredLine): StatementLine => ({
      id: line.id, date: line.date, description: line.description, reference: line.reference, amount: line.amount,
      movements: movements.filter((movement) => line.movementIds.includes(movement.id)), suggestion: suggestionOf(line),
      reconciledBy: line.reconciledBy, reconciledAt: line.reconciledAt,
    })
    const matchLine = (line: StoredLine, ids: string[]) => {
      Object.assign(line, { movementIds: ids, reconciledBy: MOCK_USER, reconciledAt: new Date().toISOString() })
      ids.forEach((id) => reconciledIds.add(id))
    }
    return { accountId, lines, movements, free, suggestionOf, view: toStatementLine, match: matchLine }
  }
  function periodOf(url: URL) {
    const errors: string[] = []
    const from = dateParam(url, 'from', errors)
    const to = dateParam(url, 'to', errors)
    if (!from) errors.push('from: Es obligatorio')
    if (!to) errors.push('to: Es obligatorio')
    return { errors, within: ({ date }: { date: string }) => date >= (from ?? '') && date <= (to ?? '') }
  }
  const paginate = <T>(items: readonly T[], page: number, size: number) => ({
    items: items.slice(page * size, (page + 1) * size), page, size, totalElements: items.length, totalPages: Math.ceil(items.length / size),
  })

  return [
    http.get(base, async ({ params, request }) => {
      const current = await openStatement(request, params)
      if (!('lines' in current)) return current
      const url = new URL(request.url)
      const { errors, within } = periodOf(url)
      const status = enumParam(url, 'status', ['PENDING', 'RECONCILED'], errors)
      const page = queryInt(url, 'page', 0, 10_000, 0, errors)
      const size = queryInt(url, 'size', 1, 100, 20, errors)
      if (errors.length > 0) return invalidResponse(errors.join('; '))
      const inPeriod = current.lines.filter(within).sort((left, right) => right.date.localeCompare(left.date))
      const movements = current.movements.filter(within)
      const matching = inPeriod.filter((line) => !status || (status === 'RECONCILED') === (line.movementIds.length > 0))
      return respondWith(200, true, 'Conciliación obtenida', {
        ...paginate(matching.map(current.view), page, size), included,
        summary: {
          lines: inPeriod.length, pendingLines: inPeriod.filter((line) => line.movementIds.length === 0).length,
          suggestedLines: inPeriod.filter((line) => current.suggestionOf(line)).length, pendingMovements: current.free.filter(within).length,
          statementNet: fromCents(netCents(inPeriod)), movementsNet: fromCents(netCents(movements)), difference: fromCents(netCents(inPeriod) - netCents(movements)),
        },
      })
    }),
    http.get(`${base}/movements`, async ({ params, request }) => {
      const current = await openStatement(request, params)
      if (!('lines' in current)) return current
      const url = new URL(request.url)
      const { errors, within } = periodOf(url)
      const page = queryInt(url, 'page', 0, 10_000, 0, errors)
      const size = queryInt(url, 'size', 1, 100, 20, errors)
      if (errors.length > 0) return invalidResponse(errors.join('; '))
      const text = normalizeText(url.searchParams.get('search') ?? '')
      const found = current.free.filter((movement) => within(movement) && [movement.number, conceptLabel(movement), movement.reference].some((value) => normalizeText(value ?? '').includes(text)))
        .sort((left, right) => right.date.localeCompare(left.date))
      return respondWith(200, true, 'Movimientos obtenidos', paginate(found, page, size))
    }),
    http.post(`${base}/statement-lines/import`, async ({ params, request }) => {
      const current = await openStatement(request, params)
      if (!('lines' in current)) return current
      if (!included) return invalidResponse(NOT_IN_PLAN)
      const { rows, validateOnly } = await request.json() as { rows: StatementRow[]; validateOnly?: boolean }
      const existingRows: number[] = []
      rows.forEach(({ occurrence, ...row }, index) => {
        const key = JSON.stringify([row.date, row.amount, row.reference, row.description, occurrence])
        if (current.lines.some((line) => line.key === key)) existingRows.push(index)
        else if (!validateOnly) current.lines.push({ ...row, key, id: crypto.randomUUID(), movementIds: [], reconciledBy: null, reconciledAt: null })
      })
      return respondWith(200, true, 'Estado de cuenta importado', { newCount: rows.length - existingRows.length, existingRows })
    }),
    http.delete(`${base}/statement-lines`, async ({ params, request }) => {
      const current = await openStatement(request, params)
      if (!('lines' in current)) return current
      const { errors, within } = periodOf(new URL(request.url))
      if (errors.length > 0) return invalidResponse(errors.join('; '))
      const kept = current.lines.filter((line) => line.movementIds.length > 0 || !within(line))
      store.set(current.accountId, kept)
      return respondWith(200, true, 'Líneas eliminadas', { count: current.lines.length - kept.length })
    }),
    http.put(`${base}/statement-lines/:lineId/movements`, async ({ params, request }) => {
      const current = await openStatement(request, params)
      if (!('lines' in current)) return current
      if (!included) return invalidResponse(NOT_IN_PLAN)
      const line = current.lines.find((line) => line.id === params.lineId)
      if (!line) return respondWith(404, false, NOT_FOUND, null)
      const { movementIds } = await request.json() as { movementIds: string[] }
      const chosen = current.movements.filter((movement) => movementIds.includes(movement.id))
      if (line.movementIds.length > 0 || chosen.some((movement) => !current.free.includes(movement))) return maskedConflict()
      if (chosen.length !== movementIds.length) return invalidResponse('movementIds: Hay movimientos que no son de esta cuenta o están anulados')
      if (netCents(chosen) !== signedCents(line.amount)) return invalidResponse('movementIds: Los movimientos deben sumar exactamente el importe de la línea')
      current.match(line, movementIds)
      return respondWith(200, true, 'Línea conciliada', current.view(line))
    }),
    http.delete(`${base}/statement-lines/:lineId/movements`, async ({ params, request }) => {
      const current = await openStatement(request, params)
      if (!('lines' in current)) return current
      const line = current.lines.find((line) => line.id === params.lineId)
      if (!line) return respondWith(404, false, NOT_FOUND, null)
      line.movementIds.forEach((id) => reconciledIds.delete(id))
      Object.assign(line, { movementIds: [], reconciledBy: null, reconciledAt: null })
      return respondWith(200, true, 'Conciliación deshecha', current.view(line))
    }),
    http.post(`${base}/suggestions`, async ({ params, request }) => {
      const current = await openStatement(request, params)
      if (!('lines' in current)) return current
      if (!included) return invalidResponse(NOT_IN_PLAN)
      const { from, to } = await request.json() as { from: string; to: string }
      const pairs = current.lines.filter((line) => line.date >= from && line.date <= to)
        .flatMap((line) => { const movement = current.suggestionOf(line); return movement ? [{ line, movement }] : [] })
      pairs.forEach(({ line, movement }) => current.match(line, [movement.id]))
      return respondWith(200, true, 'Coincidencias conciliadas', { count: pairs.length })
    }),
  ]
}
