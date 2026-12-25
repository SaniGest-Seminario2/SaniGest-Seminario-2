import { delay, http } from 'msw'
import { addMonths, endOfMonth, REASON_MAX, type MonthClosing, type MonthClosingEvent } from '@/features/reports/model/monthClosing'
import { apiBaseUrl } from '@/shared/config/env'
import { todayIso } from '@/shared/lib/businessDate'
import { companyOf, maskedConflict, MOCK_LATENCY_MS, respond } from './support'

/** Backend simulado del cierre de mes (docs/month-close.md del backend). Los demás mocks no bloquean los meses cerrados. */
export function createMonthClosingHandlers({ latencyMs = MOCK_LATENCY_MS }: { latencyMs?: number } = {}) {
  const base = `${apiBaseUrl}/companies/:companyId/month-closing`
  const states = new Map<number, { closedThrough: string | null; events: MonthClosingEvent[] }>()
  const lastClosable = () => addMonths(todayIso().slice(0, 7), -1)
  const stateOf = (companyId: number) => states.get(companyId) ?? { closedThrough: null, events: [] }
  const view = (companyId: number): MonthClosing => ({ companyId, lastClosableMonth: lastClosable(), ...stateOf(companyId) })

  const write = (action: MonthClosingEvent['action']) => async ({ params, request }: { params: Record<string, unknown>; request: Request }) => {
    await delay(latencyMs)
    const companyId = companyOf(request, params.companyId)
    if (typeof companyId !== 'number') return companyId
    const { month = '', reason } = await request.json() as { month?: string; reason?: string }
    const closing = action === 'CLOSED'
    const errors: string[] = []
    if (!/^20\d{2}-(0[1-9]|1[0-2])$/.test(month)) errors.push('month: Debe ser un mes AAAA-MM')
    else if (closing && month > lastClosable()) errors.push('month: Solo se puede cerrar un mes ya terminado')
    const text = (reason ?? '').trim()
    if (!closing && (text.length < 5 || text.length > REASON_MAX)) errors.push(`reason: Debe tener entre 5 y ${REASON_MAX} caracteres`)
    if (errors.length > 0) return respond(400, false, 'Error de validación', errors.join('; '))
    const { closedThrough, events } = stateOf(companyId)
    const isClosed = closedThrough !== null && endOfMonth(month) <= closedThrough
    if (isClosed === closing) return maskedConflict()
    states.set(companyId, {
      closedThrough: endOfMonth(closing ? month : addMonths(month, -1)),
      events: [{ action, month, reason: closing ? null : text, actorName: 'Usuario de prueba', occurredAt: new Date().toISOString() }, ...events],
    })
    return respond(200, true, closing ? 'Mes cerrado' : 'Mes reabierto', view(companyId))
  }
  return [
    http.get(base, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      return typeof companyId === 'number' ? respond(200, true, 'Cierre de mes obtenido', view(companyId)) : companyId
    }),
    http.post(`${base}/close`, write('CLOSED')),
    http.post(`${base}/reopen`, write('REOPENED')),
  ]
}
