import { baseApi, companyPath, isApiError, isUncertainWrite } from '@/shared/api'
import type {
  CashSession, CashSessionDetail, CashSessionsPage, CashSessionsParams, CloseSessionRequest, CreateCollectionRequest,
  CreateCollectionResponse, OpenSessionRequest,
} from '../model/types'

type CompanyKey = { companyId: number }
type SessionKey = CompanyKey & { sessionId: string }
type Write<B> = { body: B; idempotencyKey: string }

const sessions = (companyId: number, path = '') => companyPath(companyId, `/cash-sessions${path}`)

/** Tras un rechazo no cambió nada; tras un 504 pudo registrarse. */
const changed = (error: unknown) => !error || isUncertainWrite(error)

/**
 * Turnos y cobros en caja (contrato propuesto en ./contract.md). Las escrituras llevan `Idempotency-Key`: repetirlas
 * tras un 504 no las duplica. No se reintentan solas.
 */
export const cashApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    /** El turno abierto del usuario; `null` si no tiene (404). */
    getCurrentSession: build.query<CashSession | null, CompanyKey>({
      async queryFn({ companyId }, _api, _extra, baseQuery) {
        const result = await baseQuery(sessions(companyId, '/current'))
        if (result.error && isApiError(result.error) && result.error.status === 404) return { data: null }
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
    closeSession: build.mutation<CashSession, SessionKey & Write<CloseSessionRequest>>({
      query: ({ companyId, sessionId, body, idempotencyKey }) => ({
        url: sessions(companyId, `/${encodeURIComponent(sessionId)}/close`), method: 'POST', body, headers: { 'Idempotency-Key': idempotencyKey },
      }),
      invalidatesTags: (_r, error) => (changed(error) ? ['CashSession'] : []),
    }),
    /** Cambian el turno, la cuenta por cobrar (listado, detalle y `summary`) y la factura. */
    createCollection: build.mutation<CreateCollectionResponse, SessionKey & Write<CreateCollectionRequest>>({
      query: ({ companyId, sessionId, body, idempotencyKey }) => ({
        url: sessions(companyId, `/${encodeURIComponent(sessionId)}/collections`), method: 'POST', body,
        headers: { 'Idempotency-Key': idempotencyKey },
      }),
      invalidatesTags: (_r, error) => (changed(error) ? ['CashSession', 'Receivable', 'Invoice', 'Customer'] : []),
      // El turno refleja el cobro con la respuesta, antes de que llegue la relectura.
      async onQueryStarted({ companyId }, { dispatch, queryFulfilled }) {
        try {
          const { data } = await queryFulfilled
          dispatch(cashApi.util.updateQueryData('getCurrentSession', { companyId }, (draft) => {
            if (draft) {
              draft.totals = data.session.totals
              draft.version = data.session.version
            }
          }))
        } catch {
          // El error lo muestra el editor.
        }
      },
    }),
  }),
})

export const {
  useCloseSessionMutation, useCreateCollectionMutation, useGetCurrentSessionQuery, useGetSessionQuery, useGetSessionsQuery,
  useOpenSessionMutation,
} = cashApi
