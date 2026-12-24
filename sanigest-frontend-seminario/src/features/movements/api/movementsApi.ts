import { baseApi, companyPath, isUncertainWrite } from '@/shared/api'
import type { CreateMovementRequest, MovementDetail, MovementListParams, MovementsPageData } from '../model/types'

/**
 * Ingresos y egresos de billing-service (docs/movement-api.md del backend; notas en ./contract.md). El alta lleva
 * `Idempotency-Key`: repetirla tras un 504 no la duplica. No se reintenta sola.
 */
export const movementsApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    /** Solo se envían los parámetros con valor: los valores por defecto los decide el servidor. */
    getMovements: build.query<MovementsPageData, MovementListParams>({
      query: ({ companyId, ...params }) => ({
        url: companyPath(companyId, '/movements'),
        params: Object.fromEntries(Object.entries(params).filter(([, v]) => v !== undefined && v !== '' && v !== 0)),
      }),
      providesTags: ['Movement'],
    }),
    /** Inmutable: no se invalida con las altas. */
    getMovement: build.query<MovementDetail, { companyId: number; id: string }>({
      query: ({ companyId, id }) => companyPath(companyId, `/movements/${encodeURIComponent(id)}`),
    }),
    /** Refresca el listado y su `summary`. Un rechazo no cambió nada; tras un 504 pudo registrarse. */
    createMovement: build.mutation<MovementDetail, { companyId: number; body: CreateMovementRequest; idempotencyKey: string }>({
      query: ({ companyId, body, idempotencyKey }) => ({
        url: companyPath(companyId, '/movements'), method: 'POST', body, headers: { 'Idempotency-Key': idempotencyKey },
      }),
      invalidatesTags: (_result, error) => (error && !isUncertainWrite(error) ? [] : ['Movement']),
    }),
  }),
})

export const { useCreateMovementMutation, useGetMovementQuery, useGetMovementsQuery } = movementsApi
