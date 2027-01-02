import { baseApi, companyPath } from '@/apis/client'
import { isUncertainWrite } from '@/errors/apiError'
import type { ImportResult } from '@/services/data-import/importFile'
import type { ImportedPrice, PriceList, PriceListInput, PriceListSummary } from '@/types/priceLists'

type PriceListKey = { companyId: number; id: string }

const priceListPath = ({ companyId, id }: PriceListKey) => companyPath(companyId, `/price-lists/${encodeURIComponent(id)}`)

/** A rejection changed nothing; after a 504 it may have changed. */
const changed = (_result: unknown, error: unknown) => (error && !isUncertainWrite(error) ? [] : ['PriceList' as const])

/** The company's price lists and the customers who have them (catalog-service). */
export const priceListsApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    /** Without their prices. With `customerId`, only the one assigned to that customer. */
    getPriceLists: build.query<PriceListSummary[], { companyId: number; customerId?: string }>({
      query: ({ companyId, customerId }) => ({ url: companyPath(companyId, '/price-lists'), params: customerId ? { customerId } : {} }),
      providesTags: ['PriceList'],
    }),
    getPriceList: build.query<PriceList, PriceListKey>({
      query: priceListPath,
      providesTags: ['PriceList'],
    }),
    createPriceList: build.mutation<PriceList, { companyId: number; body: PriceListInput }>({
      query: ({ companyId, body }) => ({ url: companyPath(companyId, '/price-lists'), method: 'POST', body }),
      invalidatesTags: changed,
    }),
    updatePriceList: build.mutation<PriceList, PriceListKey & { body: PriceListInput & { version: number } }>({
      query: ({ body, ...key }) => ({ url: priceListPath(key), method: 'PUT', body }),
      invalidatesTags: changed,
    }),
    /** All or none: a price for the same item from the same quantity replaces the one the list had. */
    importPriceListItems: build.mutation<ImportResult, PriceListKey & { rows: ImportedPrice[]; validateOnly: boolean }>({
      query: ({ rows, validateOnly, ...key }) => ({ url: `${priceListPath(key)}/import`, method: 'POST', body: { rows, validateOnly } }),
      invalidatesTags: (_result, error, { validateOnly }) => (validateOnly ? [] : changed(_result, error)),
    }),
    /** `null`: the customer is left without one of their own. */
    assignPriceList: build.mutation<null, { companyId: number; customerId: string; priceListId: string | null }>({
      query: ({ companyId, customerId, priceListId }) => ({
        url: companyPath(companyId, `/customers/${encodeURIComponent(customerId)}/price-list`), method: 'PUT', body: { priceListId },
      }),
      invalidatesTags: changed,
    }),
  }),
})

export const {
  useAssignPriceListMutation, useCreatePriceListMutation, useGetPriceListQuery, useGetPriceListsQuery, useImportPriceListItemsMutation,
  useUpdatePriceListMutation,
} = priceListsApi
