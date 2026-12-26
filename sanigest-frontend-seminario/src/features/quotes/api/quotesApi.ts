import { baseApi, companyPath, isUncertainWrite } from '@/shared/api'
import { toFormFieldErrors } from '@/shared/forms/fieldPaths'
import type { CreateQuoteRequest, QuoteDetail, QuoteListParams, QuotesPage, UpdateQuoteRequest } from '../model/types'

type QuoteKey = { companyId: number; id: string }
type VersionedKey = QuoteKey & { version: number }

const quotePath = ({ companyId, id }: QuoteKey) => companyPath(companyId, `/quotes/${encodeURIComponent(id)}`)

/** billing-service (docs/quote-api.md del backend). Las escrituras no se reintentan solas. */
export const quotesApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    getQuotes: build.query<QuotesPage, QuoteListParams>({
      query: ({ companyId, ...params }) => ({
        url: companyPath(companyId, '/quotes'),
        params: Object.fromEntries(Object.entries(params).filter(([, v]) => v !== undefined && v !== '' && v !== 0)),
      }),
      providesTags: ['Quote'],
    }),
    getQuote: build.query<QuoteDetail, QuoteKey>({ query: quotePath, providesTags: ['Quote'] }),
    createQuote: build.mutation<QuoteDetail, { companyId: number; body: CreateQuoteRequest; idempotencyKey: string }>({
      query: ({ companyId, body, idempotencyKey }) => ({
        url: companyPath(companyId, '/quotes'), method: 'POST', body, headers: { 'Idempotency-Key': idempotencyKey },
      }),
      transformErrorResponse: toFormFieldErrors,
      invalidatesTags: (_result, error) => (error && !isUncertainWrite(error) ? [] : ['Quote']),
    }),
    updateQuote: build.mutation<QuoteDetail, QuoteKey & { body: UpdateQuoteRequest }>({
      query: ({ body, ...key }) => ({ url: quotePath(key), method: 'PUT', body }),
      transformErrorResponse: toFormFieldErrors,
      invalidatesTags: (_result, error) => (error && !isUncertainWrite(error) ? [] : ['Quote']),
    }),
    /** `REJECTED` si el cliente la rechazó, `OPEN` para reabrirla. También refresca tras un 409: alguien la cambió. */
    changeQuoteStatus: build.mutation<QuoteDetail, VersionedKey & { status: 'OPEN' | 'REJECTED' }>({
      query: ({ version, status, ...key }) => ({ url: `${quotePath(key)}/status`, method: 'PUT', body: { status, version } }),
      invalidatesTags: ['Quote'],
    }),
    /** Crea el borrador de factura. Repetirla devuelve la misma: es segura tras un 504. */
    convertQuote: build.mutation<QuoteDetail, VersionedKey>({
      query: ({ version, ...key }) => ({ url: `${quotePath(key)}/invoice`, method: 'POST', body: { version } }),
      invalidatesTags: ['Quote', 'Invoice'],
    }),
  }),
})

export const {
  useChangeQuoteStatusMutation, useConvertQuoteMutation, useCreateQuoteMutation, useGetQuoteQuery, useGetQuotesQuery,
  useLazyGetQuoteQuery, useUpdateQuoteMutation,
} = quotesApi
