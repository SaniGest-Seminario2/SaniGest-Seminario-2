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

/** La cuenta tras el pago: saldo, estado y versión del servidor; el pago se suma al historial. */
export function applySupplierPayment(draft: PayableDetail, { payment, balance, ...rest }: CreateSupplierPaymentResponse): void {
  draft.paid = subtractMoney(netTotal(draft), balance)
  draft.balance = balance
  Object.assign(draft, rest)
  if (toCents(balance) === 0n) draft.daysOverdue = 0
  if (!draft.payments.some((p) => p.id === payment.id)) draft.payments.push(payment)
}

type PayableKey = { companyId: number; purchaseId: string }

/**
 * Cuentas por pagar y pagos a proveedores de purchasing-service. Contrato **propuesto** (./contract.md): aún no hay
 * backend. El pago lleva `Idempotency-Key`: repetirlo tras un 504 no lo duplica. No se reintenta solo.
 */
export const payablesApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    /** Solo se envían los parámetros con valor: los valores por defecto los decide el servidor. */
    getPayables: build.query<PayablesPage, PayableListParams>({
      query: ({ companyId, ...params }) => ({
        url: companyPath(companyId, '/payables'),
        params: Object.fromEntries(Object.entries(params).filter(([, v]) => v !== undefined && v !== '' && v !== 0 && v !== false)),
      }),
      providesTags: ['Payable'],
    }),
    /** Antigüedad de saldos: una fila por proveedor con saldo, de mayor a menor. */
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
    /** Repetirla no duplica: el servidor omite los que ya existen (mismo proveedor y número). */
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
     * Tras el pago cambian la cuenta (listado y `summary`), la compra (`balance`, `paymentStatus`) y el balance
     * pendiente del proveedor. Un rechazo no cambió nada; tras un 504 pudo registrarse.
     */
    createSupplierPayment: build.mutation<CreateSupplierPaymentResponse, PayableKey & { body: CreateSupplierPaymentRequest; idempotencyKey: string }>({
      query: ({ companyId, purchaseId, body, idempotencyKey }) => ({
        url: companyPath(companyId, `/purchases/${encodeURIComponent(purchaseId)}/payments`),
        method: 'POST', body, headers: { 'Idempotency-Key': idempotencyKey },
      }),
      invalidatesTags: (_result, error) => (error && !isUncertainWrite(error) ? [] : ['Payable', 'Purchase', 'Supplier', 'Movement']),
      // El detalle refleja el pago con la respuesta, antes de que lleguen las relecturas de lo invalidado.
      async onQueryStarted({ companyId, purchaseId }, { dispatch, queryFulfilled }) {
        try {
          const { data } = await queryFulfilled
          dispatch(payablesApi.util.updateQueryData('getPayable', { companyId, purchaseId }, (draft) => applySupplierPayment(draft, data)))
        } catch {
          // El error lo muestra el modal.
        }
      },
    }),
  }),
})

export const {
  useCreateSupplierPaymentMutation, useDeleteOpeningPayableMutation, useGetPayableQuery, useGetPayablesBySupplierQuery, useGetPayablesQuery,
  useImportOpeningPayablesMutation,
} = payablesApi
