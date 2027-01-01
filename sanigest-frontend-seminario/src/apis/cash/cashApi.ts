import { currentSessionApi } from '@/apis/cash-session/currentSessionApi'
import { invoicesApi } from '@/apis/invoices/invoicesApi'
import { receivablesApi } from '@/apis/receivables/receivablesApi'
import { baseApi, companyPath } from '@/apis/client'
import { isUncertainWrite } from '@/errors/apiError'
import { fromCents, toCents } from '@/shared/lib/decimal'
import type { CashSession } from '@/types/cashSession'
import type {
  CashSessionDetail, CashSessionsPage, CashSessionsParams, CloseSessionRequest, CreateCollectionRequest, CreateCollectionResponse,
  ExtendSessionRequest, OpenSessionRequest,
} from '@/types/cash'

type CompanyKey = { companyId: number }
type SessionKey = CompanyKey & { sessionId: string }
type IdempotentWrite<B> = { body: B; idempotencyKey: string }

const cashSessionsPath = (companyId: number, path = '') => companyPath(companyId, `/cash-sessions${path}`)

/** After a rejection nothing changed; after a 504 it may have been recorded. */
const mayHaveChanged = (error: unknown) => !error || isUncertainWrite(error)

/**
 * billing-service's shifts and register collections (the backend's docs/cash-api.md; notes in ./contract.md). The
 * writes carry an `Idempotency-Key`: repeating them after a 504 does not duplicate them. They are not retried on
 * their own.
 */
export const cashApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    getSession: build.query<CashSessionDetail, SessionKey>({
      query: ({ companyId, sessionId }) => cashSessionsPath(companyId, `/${encodeURIComponent(sessionId)}`),
      providesTags: ['CashSession'],
    }),
    getSessions: build.query<CashSessionsPage, CashSessionsParams>({
      query: ({ companyId, ...params }) => ({
        url: cashSessionsPath(companyId),
        params: Object.fromEntries(Object.entries(params).filter(([, value]) => value !== undefined && value !== '')),
      }),
      providesTags: ['CashSession'],
    }),
    openSession: build.mutation<CashSession, CompanyKey & IdempotentWrite<OpenSessionRequest>>({
      query: ({ companyId, body, idempotencyKey }) => ({
        url: cashSessionsPath(companyId), method: 'POST', body, headers: { 'Idempotency-Key': idempotencyKey },
      }),
      invalidatesTags: (_result, error) => (mayHaveChanged(error) ? ['CashSession'] : []),
    }),
    /** Without a key: `version` prevents adding the hours twice. */
    extendSession: build.mutation<CashSession, SessionKey & { body: ExtendSessionRequest }>({
      query: ({ companyId, sessionId, body }) => ({
        url: cashSessionsPath(companyId, `/${encodeURIComponent(sessionId)}/extend`), method: 'POST', body,
      }),
      invalidatesTags: (_result, error) => (mayHaveChanged(error) ? ['CashSession'] : []),
    }),
    closeSession: build.mutation<CashSession, SessionKey & IdempotentWrite<CloseSessionRequest>>({
      query: ({ companyId, sessionId, body, idempotencyKey }) => ({
        url: cashSessionsPath(companyId, `/${encodeURIComponent(sessionId)}/close`), method: 'POST', body, headers: { 'Idempotency-Key': idempotencyKey },
      }),
      invalidatesTags: (_result, error) => (mayHaveChanged(error) ? ['CashSession'] : []),
    }),
    /**
     * The shift, the receivable (list, detail and `summary`), the invoice (record and list) and the customer's balance
     * change. The response is applied to whatever is cached before the re-reads of what was invalidated arrive.
     */
    createCollection: build.mutation<CreateCollectionResponse, SessionKey & IdempotentWrite<CreateCollectionRequest>>({
      query: ({ companyId, sessionId, body, idempotencyKey }) => ({
        url: cashSessionsPath(companyId, `/${encodeURIComponent(sessionId)}/collections`), method: 'POST', body,
        headers: { 'Idempotency-Key': idempotencyKey },
      }),
      invalidatesTags: (_result, error) => (mayHaveChanged(error) ? ['CashSession', 'Receivable', 'Invoice', 'Customer', 'Movement'] : []),
      async onQueryStarted({ companyId, sessionId, body }, { dispatch, getState, queryFulfilled }) {
        let data: CreateCollectionResponse
        try {
          ({ data } = await queryFulfilled)
        } catch {
          return // The editor shows the error.
        }
        const { session, invoice } = data
        const invoiceId = body.invoiceId
        const toSession = (draft: CashSession | null) => {
          if (draft && draft.id === sessionId) Object.assign(draft, { totals: session.totals, version: session.version })
        }
        dispatch(currentSessionApi.util.updateQueryData('getCurrentSession', { companyId }, toSession))
        dispatch(cashApi.util.updateQueryData('getSession', { companyId, sessionId }, (draft) => {
          toSession(draft)
          if (!draft.collections.some((collection) => collection.id === data.collection.id)) draft.collections.unshift(data.collection)
        }))
        const paid = invoice.paymentStatus === 'PAID'
        dispatch(receivablesApi.util.updateQueryData('getReceivable', { companyId, invoiceId }, (draft) => {
          draft.collected = fromCents(toCents(draft.total) - toCents(draft.credited) - toCents(invoice.balance))
          Object.assign(draft, { balance: invoice.balance, paymentStatus: invoice.paymentStatus, invoiceVersion: invoice.invoiceVersion })
          if (paid) draft.daysOverdue = 0
        }))
        const state = getState() as Parameters<typeof receivablesApi.util.selectCachedArgsForQuery>[0]
          & Parameters<typeof invoicesApi.util.selectCachedArgsForQuery>[0]
        for (const args of receivablesApi.util.selectCachedArgsForQuery(state, 'getReceivables')) {
          if (args.companyId !== companyId) continue
          dispatch(receivablesApi.util.updateQueryData('getReceivables', args, (page) => {
            const row = page.items.find((receivable) => receivable.invoiceId === invoiceId)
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
            const row = page.items.find((invoice) => invoice.id === invoiceId)
            if (row) Object.assign(row, { balance: invoice.balance, paymentStatus: invoice.paymentStatus })
          }))
        }
      },
    }),
  }),
})

export const {
  useCloseSessionMutation, useCreateCollectionMutation, useExtendSessionMutation, useGetSessionQuery,
  useGetSessionsQuery, useOpenSessionMutation,
} = cashApi
