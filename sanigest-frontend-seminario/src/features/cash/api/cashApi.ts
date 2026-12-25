import { invoicesApi } from '@/features/invoices/api/invoicesApi'
import { receivablesApi } from '@/features/receivables/api/receivablesApi'
import { baseApi, companyPath, isApiError, isUncertainWrite } from '@/shared/api'
import { fromCents, toCents } from '@/shared/lib/decimal'
import type {
  CashSession, CashSessionDetail, CashSessionsPage, CashSessionsParams, CloseSessionRequest, CreateCollectionRequest,
  CreateCollectionResponse, ExtendSessionRequest, OpenSessionRequest,
} from '../model/types'

type CompanyKey = { companyId: number }
type SessionKey = CompanyKey & { sessionId: string }
type Write<B> = { body: B; idempotencyKey: string }

const sessions = (companyId: number, path = '') => companyPath(companyId, `/cash-sessions${path}`)

/** Tras un rechazo no cambió nada; tras un 504 pudo registrarse. */
const changed = (error: unknown) => !error || isUncertainWrite(error)

/** El 404 de `GET /current`: el usuario no tiene turno abierto. Es la caja cerrada, no un error. */
export const isNoOpenSession = (error: unknown) => isApiError(error) && error.status === 404

/**
 * Turnos y cobros en caja de billing-service (docs/cash-api.md del backend; notas en ./contract.md). Las escrituras
 * llevan `Idempotency-Key`: repetirlas tras un 504 no las duplica. No se reintentan solas.
 */
export const cashApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    /** El turno abierto del usuario; `null` si no tiene (404). */
    getCurrentSession: build.query<CashSession | null, CompanyKey>({
      async queryFn({ companyId }, _api, _extra, baseQuery) {
        const result = await baseQuery(sessions(companyId, '/current'))
        if (result.error && isNoOpenSession(result.error)) return { data: null }
        return result.error ? { error: result.error } : { data: result.data as CashSession }
      },
      providesTags: ['CashSession'],
    }),
    getSession: build.query<CashSessionDetail, SessionKey>({
      query: ({ companyId, sessionId }) => sessions(companyId, `/${encodeURIComponent(sessionId)}`),
      providesTags: ['CashSession'],
    }),
    getSessions: build.query<CashSessionsPage, CashSessionsParams>({
      query: ({ companyId, ...params }) => ({
        url: sessions(companyId),
        params: Object.fromEntries(Object.entries(params).filter(([, v]) => v !== undefined && v !== '')),
      }),
      providesTags: ['CashSession'],
    }),
    openSession: build.mutation<CashSession, CompanyKey & Write<OpenSessionRequest>>({
      query: ({ companyId, body, idempotencyKey }) => ({
        url: sessions(companyId), method: 'POST', body, headers: { 'Idempotency-Key': idempotencyKey },
      }),
      invalidatesTags: (_r, error) => (changed(error) ? ['CashSession'] : []),
    }),
    /** Sin clave: `version` impide sumar las horas dos veces. */
    extendSession: build.mutation<CashSession, SessionKey & { body: ExtendSessionRequest }>({
      query: ({ companyId, sessionId, body }) => ({
        url: sessions(companyId, `/${encodeURIComponent(sessionId)}/extend`), method: 'POST', body,
      }),
      invalidatesTags: (_r, error) => (changed(error) ? ['CashSession'] : []),
    }),
    closeSession: build.mutation<CashSession, SessionKey & Write<CloseSessionRequest>>({
      query: ({ companyId, sessionId, body, idempotencyKey }) => ({
        url: sessions(companyId, `/${encodeURIComponent(sessionId)}/close`), method: 'POST', body, headers: { 'Idempotency-Key': idempotencyKey },
      }),
      invalidatesTags: (_r, error) => (changed(error) ? ['CashSession'] : []),
    }),
    /**
     * Cambian el turno, la cuenta por cobrar (listado, detalle y `summary`), la factura (ficha y listado) y el saldo del
     * cliente. La respuesta se aplica a lo que haya en caché antes de que lleguen las relecturas de lo invalidado.
     */
    createCollection: build.mutation<CreateCollectionResponse, SessionKey & Write<CreateCollectionRequest>>({
      query: ({ companyId, sessionId, body, idempotencyKey }) => ({
        url: sessions(companyId, `/${encodeURIComponent(sessionId)}/collections`), method: 'POST', body,
        headers: { 'Idempotency-Key': idempotencyKey },
      }),
      invalidatesTags: (_r, error) => (changed(error) ? ['CashSession', 'Receivable', 'Invoice', 'Customer', 'Movement'] : []),
      async onQueryStarted({ companyId, sessionId, body }, { dispatch, getState, queryFulfilled }) {
        let data: CreateCollectionResponse
        try {
          ({ data } = await queryFulfilled)
        } catch {
          return // El error lo muestra el editor.
        }
        const { session, invoice } = data
        const invoiceId = body.invoiceId
        const toSession = (draft: CashSession | null) => {
          if (draft && draft.id === sessionId) Object.assign(draft, { totals: session.totals, version: session.version })
        }
        dispatch(cashApi.util.updateQueryData('getCurrentSession', { companyId }, toSession))
        dispatch(cashApi.util.updateQueryData('getSession', { companyId, sessionId }, (draft) => {
          toSession(draft)
          if (!draft.collections.some((c) => c.id === data.collection.id)) draft.collections.unshift(data.collection)
        }))
        const paid = invoice.paymentStatus === 'PAID'
        dispatch(receivablesApi.util.updateQueryData('getReceivable', { companyId, invoiceId }, (draft) => {
          draft.collected = fromCents(toCents(draft.total) - toCents(draft.credited) - toCents(invoice.balance))
          Object.assign(draft, { balance: invoice.balance, paymentStatus: invoice.paymentStatus, invoiceVersion: invoice.invoiceVersion })
          if (paid) draft.daysOverdue = 0
        }))
        const state = getState() as Parameters<typeof receivablesApi.util.selectCachedArgsForQuery>[0]
        for (const args of receivablesApi.util.selectCachedArgsForQuery(state, 'getReceivables')) {
          if (args.companyId !== companyId) continue
          dispatch(receivablesApi.util.updateQueryData('getReceivables', args, (page) => {
            const row = page.items.find((r) => r.invoiceId === invoiceId)
            if (!row) return
            row.collected = fromCents(toCents(row.total) - toCents(row.credited) - toCents(invoice.balance))
            Object.assign(row, { balance: invoice.balance, paymentStatus: invoice.paymentStatus })
          }))
        }
        dispatch(invoicesApi.util.updateQueryData('getInvoice', { companyId, id: invoiceId }, (draft) => {
          Object.assign(draft, { balance: invoice.balance, paymentStatus: invoice.paymentStatus, version: invoice.invoiceVersion })
        }))
        for (const args of invoicesApi.util.selectCachedArgsForQuery(state, 'getInvoices')) {
          if (args.companyId !== companyId) continue
          dispatch(invoicesApi.util.updateQueryData('getInvoices', args, (page) => {
            const row = page.items.find((r) => r.id === invoiceId)
            if (row) Object.assign(row, { balance: invoice.balance, paymentStatus: invoice.paymentStatus })
          }))
        }
      },
    }),
  }),
})

export const {
  useCloseSessionMutation, useCreateCollectionMutation, useExtendSessionMutation, useGetCurrentSessionQuery, useGetSessionQuery,
  useGetSessionsQuery, useOpenSessionMutation,
} = cashApi
