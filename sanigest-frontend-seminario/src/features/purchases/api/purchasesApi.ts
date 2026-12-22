import { baseApi, companyPath, isUncertainWrite } from '@/shared/api'
import { toFormFieldErrors } from '@/shared/forms/fieldPaths'
import type {
  CreatePurchaseRequest, PurchaseDetail, PurchaseListParams, PurchasesPage, UpdatePurchaseRequest,
} from '../model/types'

type PurchaseKey = { companyId: number; id: string }

const purchasePath = ({ companyId, id }: PurchaseKey) => companyPath(companyId, `/purchases/${encodeURIComponent(id)}`)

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
      invalidatesTags: (_result, error) => (error && !isUncertainWrite(error) ? [] : ['Purchase']),
    }),
    /** Solo borradores: un registro `REGISTERED` responde 409. */
    updatePurchase: build.mutation<PurchaseDetail, PurchaseKey & { body: UpdatePurchaseRequest }>({
      query: ({ body, ...key }) => ({ url: purchasePath(key), method: 'PUT', body }),
      transformErrorResponse: toFormFieldErrors,
      invalidatesTags: (_result, error) => (error && !isUncertainWrite(error) ? [] : ['Purchase']),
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
  useCreatePurchaseMutation, useGetPurchaseQuery, useGetPurchasesQuery, useLazyGetPurchaseQuery, useUpdatePurchaseMutation,
} = purchasesApi
