import { delay, http } from 'msw'
import { firstFilingDay, TAX_FORMS, type TaxFilingEvent, type TaxFilings } from '@/features/reports/model/taxFilings'
import { apiBaseUrl } from '@/shared/config/env'
import { todayIso } from '@/shared/lib/businessDate'
import { companyOf, maskedConflict, MOCK_LATENCY_MS, respond } from './support'

/** Backend simulado de las declaraciones presentadas (docs/tax-filings.md del backend). */
export function createTaxFilingHandlers({ latencyMs = MOCK_LATENCY_MS }: { latencyMs?: number } = {}) {
  const base = `${apiBaseUrl}/companies/:companyId/tax-filings`
  /** Los más recientes primero, por empresa y mes. */
  const states = new Map<string, TaxFilingEvent[]>()
  const eventsOf = (companyId: number, month: string) => states.get(`${companyId}/${month}`) ?? []
  const view = (companyId: number, month: string): TaxFilings => {
    const events = eventsOf(companyId, month)
    const filings = TAX_FORMS.map((form) => events.find((e) => e.form === form)).filter((e) => e?.action === 'FILED') as TaxFilingEvent[]
    return { companyId, month, filings, events }
  }
  const write = (action: TaxFilingEvent['action']) => async ({ params, request }: { params: Record<string, unknown>; request: Request }) => {
    await delay(latencyMs)
    const companyId = companyOf(request, params.companyId)
    if (typeof companyId !== 'number') return companyId
    const { month = '', form, filedOn = '' } = await request.json() as { month?: string; form?: TaxFilingEvent['form']; filedOn?: string }
    const filing = action === 'FILED'
    const errors: string[] = []
    if (!/^20\d{2}-(0[1-9]|1[0-2])$/.test(month)) errors.push('month: Debe ser un mes AAAA-MM')
    else if (filing && (filedOn < firstFilingDay(month) || filedOn > todayIso())) {
      errors.push('filedOn: Debe ser posterior al mes declarado y no puede ser futura')
    }
    if (!form || !TAX_FORMS.includes(form)) errors.push('form: Debe ser 606, 607, 608 o IT1')
    if (errors.length > 0 || !form) return respond(400, false, 'Error de validación', errors.join('; '))
    if (view(companyId, month).filings.some((f) => f.form === form) === filing) return maskedConflict()
    states.set(`${companyId}/${month}`, [
      { form, action, filedOn: filing ? filedOn : null, actorName: 'Usuario de prueba', occurredAt: new Date().toISOString() },
      ...eventsOf(companyId, month),
    ])
    return respond(200, true, filing ? 'Declaración marcada como presentada' : 'Marca de presentado quitada', view(companyId, month))
  }
  return [
    http.get(base, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      return respond(200, true, 'Declaraciones presentadas obtenidas', view(companyId, new URL(request.url).searchParams.get('month') ?? ''))
    }),
    http.post(`${base}/mark`, write('FILED')),
    http.post(`${base}/undo`, write('UNDONE')),
  ]
}
