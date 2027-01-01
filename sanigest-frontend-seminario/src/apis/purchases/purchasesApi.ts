import { baseApi, companyPath } from '@/apis/client'
import { isUncertainWrite } from '@/errors/apiError'
import { toFormFieldErrors } from '@/errors/fieldPaths'
import type { CreateSupplierNoteRequest, SupplierNote, SupplierNotes } from '@/services/purchases/supplierNotes'
import type {
  CreatePurchaseRequest, CreateReceptionRequest, CreateReceptionResponse, PurchaseDetail, PurchaseListParams, PurchaseReceptions, PurchasesPage, UpdatePurchaseRequest,
} from '@/types/purchases'

type PurchaseKey = { companyId: number; id: string }

const purchasePath = ({ companyId, id }: PurchaseKey) => companyPath(companyId, `/purchases/${encodeURIComponent(id)}`)

/** When it is registered on credit it creates the debt with the supplier; with complete reception, it adds stock. */
const CHANGED_BY_PURCHASE = ['Purchase', 'Payable', 'Supplier', 'Product', 'Movement'] as const

/**
 * Proposed contract: ./contract.md. When the backend exists only this folder should change. The writes are not
 * retried: after a 504 they may have been saved. The creation carries an `Idempotency-Key` so that repeating it does
 * not duplicate.
 */
export const purchasesApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    /** Only the parameters with a value are sent: the server decides the default values. */
    getPurchases: build.query<PurchasesPage, PurchaseListParams>({
      query: ({ companyId, ...params }) => ({
        url: companyPath(companyId, '/purchases'),
        params: Object.fromEntries(Object.entries(params).filter(([, value]) => value !== undefined && value !== '' && value !== 0)),
      }),
      providesTags: ['Purchase'],
    }),
    getPurchase: build.query<PurchaseDetail, PurchaseKey>({
      query: purchasePath,
      providesTags: ['Purchase'],
    }),
    createPurchase: build.mutation<PurchaseDetail, { companyId: number; body: CreatePurchaseRequest; idempotencyKey: string }>({
      query: ({ companyId, body, idempotencyKey }) => ({
        url: companyPath(companyId, '/purchases'), method: 'POST', body, headers: { 'Idempotency-Key': idempotencyKey },
      }),
      transformErrorResponse: toFormFieldErrors,
      invalidatesTags: (_result, error) => (error && !isUncertainWrite(error) ? [] : CHANGED_BY_PURCHASE),
    }),
    /** Only registered purchases; a draft, an expense or an asset answer 404. */
    getReceptions: build.query<PurchaseReceptions, { companyId: number; purchaseId: string }>({
      query: ({ companyId, purchaseId }) => `${purchasePath({ companyId, id: purchaseId })}/receptions`,
      providesTags: ['Purchase'],
    }),
    /** Adds what was received to the stock and raises the purchase's version (the one payments require). */
    createReception: build.mutation<
      CreateReceptionResponse, { companyId: number; purchaseId: string; body: CreateReceptionRequest; idempotencyKey: string }
    >({
      query: ({ companyId, purchaseId, body, idempotencyKey }) => ({
        url: `${purchasePath({ companyId, id: purchaseId })}/receptions`, method: 'POST', body, headers: { 'Idempotency-Key': idempotencyKey },
      }),
      transformErrorResponse: toFormFieldErrors,
      invalidatesTags: (_result, error) => (error && !isUncertainWrite(error) ? [] : CHANGED_BY_PURCHASE),
    }),
    /** The supplier's credit and debit notes and what can still be returned to them. */
    getSupplierNotes: build.query<SupplierNotes, { companyId: number; purchaseId: string }>({
      query: ({ companyId, purchaseId }) => `${purchasePath({ companyId, id: purchaseId })}/supplier-notes`,
      providesTags: ['Purchase'],
    }),
    /** Changes the balance; depending on the case, it moves money and takes what was returned out of stock. */
    createSupplierNote: build.mutation<
      SupplierNote, { companyId: number; purchaseId: string; body: CreateSupplierNoteRequest; idempotencyKey: string }
    >({
      query: ({ companyId, purchaseId, body, idempotencyKey }) => ({
        url: `${purchasePath({ companyId, id: purchaseId })}/supplier-notes`, method: 'POST', body, headers: { 'Idempotency-Key': idempotencyKey },
      }),
      transformErrorResponse: toFormFieldErrors,
      invalidatesTags: (_result, error) => (error && !isUncertainWrite(error) ? [] : CHANGED_BY_PURCHASE),
    }),
    /** Drafts only: a `REGISTERED` document answers 409. */
    updatePurchase: build.mutation<PurchaseDetail, PurchaseKey & { body: UpdatePurchaseRequest }>({
      query: ({ body, ...key }) => ({ url: purchasePath(key), method: 'PUT', body }),
      transformErrorResponse: toFormFieldErrors,
      invalidatesTags: (_result, error) => (error && !isUncertainWrite(error) ? [] : CHANGED_BY_PURCHASE),
      // The record opens with what was saved, without showing the previous data for an instant.
      async onQueryStarted({ companyId, id }, { dispatch, queryFulfilled }) {
        try {
          const { data } = await queryFulfilled
          dispatch(purchasesApi.util.updateQueryData('getPurchase', { companyId, id }, () => data))
        } catch {
          // The screen shows the error.
        }
      },
    }),
  }),
})

export const {
  useCreatePurchaseMutation, useCreateReceptionMutation, useCreateSupplierNoteMutation, useGetPurchaseQuery, useGetPurchasesQuery, useGetReceptionsQuery, useGetSupplierNotesQuery,
  useLazyGetPurchaseQuery, useUpdatePurchaseMutation,
} = purchasesApi
