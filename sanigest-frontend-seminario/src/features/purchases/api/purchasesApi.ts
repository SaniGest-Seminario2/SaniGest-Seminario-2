import { baseApi, companyPath, isUncertainWrite } from '@/shared/api'
import { toFormFieldErrors } from '@/shared/forms/fieldPaths'
import type { CreateSupplierNoteRequest, SupplierNote, SupplierNotes } from '../model/supplierNotes'
import type {
  CreatePurchaseRequest, CreateReceptionRequest, CreateReceptionResponse, PurchaseDetail, PurchaseListParams, PurchaseReceptions, PurchasesPage, UpdatePurchaseRequest,
} from '../model/types'

type PurchaseKey = { companyId: number; id: string }

const purchasePath = ({ companyId, id }: PurchaseKey) => companyPath(companyId, `/purchases/${encodeURIComponent(id)}`)

/** Al registrarse a crédito crea la deuda con el proveedor; con recepción completa, suma existencias. */
const CHANGED_BY_PURCHASE = ['Purchase', 'Payable', 'Supplier', 'Product', 'Movement'] as const

/**
 * Contrato propuesto: ./contract.md. Cuando exista el backend solo debería cambiar esta carpeta. Las escrituras no se
 * reintentan: tras un 504 pudieron guardarse. El alta lleva `Idempotency-Key` para que repetirla no duplique.
 */
export const purchasesApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    /** Solo se envían los parámetros con valor: los valores por defecto los decide el servidor. */
    getPurchases: build.query<PurchasesPage, PurchaseListParams>({
      query: ({ companyId, ...params }) => ({
        url: companyPath(companyId, '/purchases'),
        params: Object.fromEntries(Object.entries(params).filter(([, v]) => v !== undefined && v !== '' && v !== 0)),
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
    /** Solo compras registradas; un borrador, un gasto o un activo responden 404. */
    getReceptions: build.query<PurchaseReceptions, { companyId: number; purchaseId: string }>({
      query: ({ companyId, purchaseId }) => `${purchasePath({ companyId, id: purchaseId })}/receptions`,
      providesTags: ['Purchase'],
    }),
    /** Suma lo recibido a las existencias y sube la versión de la compra (la que exigen los pagos). */
    createReception: build.mutation<
      CreateReceptionResponse, { companyId: number; purchaseId: string; body: CreateReceptionRequest; idempotencyKey: string }
    >({
      query: ({ companyId, purchaseId, body, idempotencyKey }) => ({
        url: `${purchasePath({ companyId, id: purchaseId })}/receptions`, method: 'POST', body, headers: { 'Idempotency-Key': idempotencyKey },
      }),
      transformErrorResponse: toFormFieldErrors,
      invalidatesTags: (_result, error) => (error && !isUncertainWrite(error) ? [] : CHANGED_BY_PURCHASE),
    }),
    /** Notas de crédito y débito del proveedor y lo que aún se le puede devolver. */
    getSupplierNotes: build.query<SupplierNotes, { companyId: number; purchaseId: string }>({
      query: ({ companyId, purchaseId }) => `${purchasePath({ companyId, id: purchaseId })}/supplier-notes`,
      providesTags: ['Purchase'],
    }),
    /** Cambia el saldo; según el caso, mueve dinero y saca de existencias lo devuelto. */
    createSupplierNote: build.mutation<
      SupplierNote, { companyId: number; purchaseId: string; body: CreateSupplierNoteRequest; idempotencyKey: string }
    >({
      query: ({ companyId, purchaseId, body, idempotencyKey }) => ({
        url: `${purchasePath({ companyId, id: purchaseId })}/supplier-notes`, method: 'POST', body, headers: { 'Idempotency-Key': idempotencyKey },
      }),
      transformErrorResponse: toFormFieldErrors,
      invalidatesTags: (_result, error) => (error && !isUncertainWrite(error) ? [] : CHANGED_BY_PURCHASE),
    }),
    /** Solo borradores: un registro `REGISTERED` responde 409. */
    updatePurchase: build.mutation<PurchaseDetail, PurchaseKey & { body: UpdatePurchaseRequest }>({
      query: ({ body, ...key }) => ({ url: purchasePath(key), method: 'PUT', body }),
      transformErrorResponse: toFormFieldErrors,
      invalidatesTags: (_result, error) => (error && !isUncertainWrite(error) ? [] : CHANGED_BY_PURCHASE),
      // La ficha se abre con lo guardado, sin mostrar un instante los datos anteriores.
      async onQueryStarted({ companyId, id }, { dispatch, queryFulfilled }) {
        try {
          const { data } = await queryFulfilled
          dispatch(purchasesApi.util.updateQueryData('getPurchase', { companyId, id }, () => data))
        } catch {
          // El error lo muestra la pantalla.
        }
      },
    }),
  }),
})

export const {
  useCreatePurchaseMutation, useCreateReceptionMutation, useCreateSupplierNoteMutation, useGetPurchaseQuery, useGetPurchasesQuery, useGetReceptionsQuery, useGetSupplierNotesQuery,
  useLazyGetPurchaseQuery, useUpdatePurchaseMutation,
} = purchasesApi
