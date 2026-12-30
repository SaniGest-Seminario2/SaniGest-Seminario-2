import type { AgingReport, AgingReportParams, AgingRow } from '@/features/shared-ledger/model/agingReport'
import type { ImportResult } from '@/features/data-import/model/importer'
import { baseApi, companyPath, isUncertainWrite } from '@/shared/api'
import { netTotal } from '@/features/purchases/model/supplierNotes'
import { subtractMoney, toCents } from '@/shared/lib/decimal'
import type {
  CreateSupplierPaymentRequest, CreateSupplierPaymentResponse, OpeningPayable, PayableDetail, PayableListParams, PayablesPage,
} from '../model/types'

type PayablesByParty = Omit<AgingReport, 'items'> & {
  items: (Omit<AgingRow, 'id' | 'name'> & { supplierId: string; supplierName: string })[]
}

/** The payable after the payment: the server's balance, status and version; the payment is added to the history. */
export function applySupplierPayment(draft: PayableDetail, { payment, balance, ...rest }: CreateSupplierPaymentResponse): void {
  draft.paid = subtractMoney(netTotal(draft), balance)
  draft.balance = balance
  Object.assign(draft, rest)
  if (toCents(balance) === 0n) draft.daysOverdue = 0
  if (!draft.payments.some((p) => p.id === payment.id)) draft.payments.push(payment)
}

type PayableKey = { companyId: number; purchaseId: string }

/**
 * purchasing-service's accounts payable and supplier payments. **Proposed** contract (./contract.md): there is no
 * backend yet. The payment carries an `Idempotency-Key`: repeating it after a 504 does not duplicate it. It is not
 * retried on its own.
 */
export const payablesApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    /** Only the parameters with a value are sent: the server decides the default values. */
    getPayables: build.query<PayablesPage, PayableListParams>({
      query: ({ companyId, ...params }) => ({
        url: companyPath(companyId, '/payables'),
        params: Object.fromEntries(Object.entries(params).filter(([, v]) => v !== undefined && v !== '' && v !== 0 && v !== false)),
      }),
      providesTags: ['Payable'],
    }),
    /** Aging of balances: one row per supplier with a balance, from highest to lowest. */
    getPayablesBySupplier: build.query<AgingReport, AgingReportParams>({
      query: ({ companyId, ...params }) => ({ url: companyPath(companyId, '/payables/by-supplier'), params }),
      transformResponse: ({ items, ...rest }: PayablesByParty) => ({
        ...rest, items: items.map(({ supplierId, supplierName, ...amounts }) => ({ id: supplierId, name: supplierName, ...amounts })),
      }),
      providesTags: ['Payable'],
    }),
    getPayable: build.query<PayableDetail, PayableKey>({
      query: ({ companyId, purchaseId }) => companyPath(companyId, `/payables/${encodeURIComponent(purchaseId)}`),
      providesTags: ['Payable'],
    }),
    /** Repeating it does not duplicate: the server skips the ones that already exist (same supplier and number). */
    importOpeningPayables: build.mutation<ImportResult, { companyId: number; rows: OpeningPayable[]; validateOnly: boolean }>({
      query: ({ companyId, ...body }) => ({ url: companyPath(companyId, '/payables/opening-balances/import'), method: 'POST', body }),
      invalidatesTags: (_result, _error, { validateOnly }) => (validateOnly ? [] : ['Payable', 'Supplier']),
    }),
    deleteOpeningPayable: build.mutation<null, PayableKey>({
      query: ({ companyId, purchaseId }) => ({
        url: companyPath(companyId, `/payables/opening-balances/${encodeURIComponent(purchaseId)}`), method: 'DELETE',
      }),
      invalidatesTags: ['Payable', 'Supplier'],
    }),
    /**
     * After the payment the payable (list and `summary`), the purchase (`balance`, `paymentStatus`) and the
     * supplier's outstanding balance change. A rejection changed nothing; after a 504 it may have been
     * recorded.
     */
    createSupplierPayment: build.mutation<CreateSupplierPaymentResponse, PayableKey & { body: CreateSupplierPaymentRequest; idempotencyKey: string }>({
      query: ({ companyId, purchaseId, body, idempotencyKey }) => ({
        url: companyPath(companyId, `/purchases/${encodeURIComponent(purchaseId)}/payments`),
        method: 'POST', body, headers: { 'Idempotency-Key': idempotencyKey },
      }),
      invalidatesTags: (_result, error) => (error && !isUncertainWrite(error) ? [] : ['Payable', 'Purchase', 'Supplier', 'Movement']),
      // The detail reflects the payment with the response, before the re-reads of what was invalidated arrive.
      async onQueryStarted({ companyId, purchaseId }, { dispatch, queryFulfilled }) {
        try {
          const { data } = await queryFulfilled
          dispatch(payablesApi.util.updateQueryData('getPayable', { companyId, purchaseId }, (draft) => applySupplierPayment(draft, data)))
        } catch {
          // The modal shows the error.
        }
      },
    }),
  }),
})

export const {
  useCreateSupplierPaymentMutation, useDeleteOpeningPayableMutation, useGetPayableQuery, useGetPayablesBySupplierQuery, useGetPayablesQuery,
  useImportOpeningPayablesMutation,
} = payablesApi
