import { delay, http } from 'msw'
import { MAX_QUESTION, type AssistantAnswer, type AssistantCapabilities, type Suggestion } from '@/types/assistant'
import { apiBaseUrl } from '@/shared/config/env'
import { companyOf, MOCK_LATENCY_MS, respondWith } from './mockSupport'

/** Simulated assistant, with a cashier's topics: it always answers the same and does not allow asking about sales. */

const OVERDUE: Suggestion = { label: '¿Qué facturas están vencidas?', prompt: '¿Qué facturas están vencidas?', complete: true }
const FIND: Suggestion = { label: 'Buscar una factura', prompt: 'Busca la factura FAC-', complete: false }

export const CAPABILITIES: AssistantCapabilities = {
  available: true,
  starters: [OVERDUE, FIND],
  topics: [
    { id: 'receivables', name: 'Cobros pendientes', suggestions: [OVERDUE] },
    { id: 'invoices', name: 'Facturas', suggestions: [FIND] },
  ],
}

const ANSWER: AssistantAnswer = {
  answer: 'Hay 2 facturas vencidas por RD$ 3,540.00.', outcome: 'ANSWERED',
  links: [{ label: 'Ver cuentas vencidas', path: '/receivables?status=OVERDUE' }], suggestions: [],
}
const DENIED: AssistantAnswer = {
  answer: 'Tu rol no incluye las ventas de la empresa.', outcome: 'NO_PERMISSION', links: [], suggestions: [FIND, OVERDUE],
}

export function createAssistantHandlers({ latency = MOCK_LATENCY_MS } = {}) {
  const base = `${apiBaseUrl}/companies/:companyId/assistant`
  return [
    http.get(`${base}/capabilities`, async ({ request, params }) => {
      await delay(latency)
      const company = companyOf(request, params.companyId)
      return typeof company === 'number' ? respondWith(200, true, 'Temas del asistente obtenidos', CAPABILITIES) : company
    }),
    http.post(`${base}/ask`, async ({ request, params }) => {
      await delay(latency)
      const company = companyOf(request, params.companyId)
      if (typeof company !== 'number') return company
      const { question } = await request.json() as { question?: string }
      if (!question?.trim() || question.length > MAX_QUESTION) {
        return respondWith(400, false, 'Error de validación', 'question: Es obligatorio')
      }
      return respondWith(200, true, 'Respuesta del asistente', /venta|vendi/i.test(question) ? DENIED : ANSWER)
    }),
  ]
}
