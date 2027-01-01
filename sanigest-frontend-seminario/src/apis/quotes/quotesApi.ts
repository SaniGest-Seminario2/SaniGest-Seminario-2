import { baseApi, companyPath } from '@/apis/client'
import { isUncertainWrite } from '@/errors/apiError'
import { toFormFieldErrors } from '@/errors/fieldPaths'
import type { CreateQuoteRequest, QuoteDetail, QuoteListParams, QuotesPage, UpdateQuoteRequest } from '@/types/quotes'

type QuoteKey = { companyId: number; id: string }
type VersionedKey = QuoteKey & { version: number }

const quotePath = ({ companyId, id }: QuoteKey) => companyPath(companyId, `/quotes/${encodeURIComponent(id)}`)

/** billing-service (the backend's docs/quote-api.md). The writes are not retried on their own. */
export const quotesApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    getQuotes: build.query<QuotesPage, QuoteListParams>({
      query: ({ companyId, ...params }) => ({
        url: companyPath(companyId, '/quotes'),
        params: Object.fromEntries(Object.entries(params).filter(([, value]) => value !== undefined && value !== '' && value !== 0)),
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
    /** `REJECTED` if the customer rejected it, `OPEN` to reopen it. It also refreshes after a 409: someone changed it. */
    changeQuoteStatus: build.mutation<QuoteDetail, VersionedKey & { status: 'OPEN' | 'REJECTED' }>({
      query: ({ version, status, ...key }) => ({ url: `${quotePath(key)}/status`, method: 'PUT', body: { status, version } }),
      invalidatesTags: ['Quote'],
    }),
    /** Creates the invoice draft. Repeating it returns the same one: it is safe after a 504. */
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
