import { baseApi, companyPath } from '@/shared/api'
import type { CompanySettingsBody, UpdateCompanySettingsRequest } from '../model/types'

/** Contrato: docs/api/company-settings.md (implementado en company-service y el gateway). */
export const companySettingsApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    getCompanySettings: build.query<CompanySettingsBody, number>({
      query: (companyId) => companyPath(companyId, '/settings'),
      providesTags: (_result, _error, companyId) => [{ type: 'CompanySettings', id: companyId }],
    }),
    /**
     * No se reintenta (tras un 504 pudo confirmarse). La respuesta reemplaza la caché en lugar de invalidarla: es la
     * versión recién guardada y un refetch no aportaría nada.
     */
    updateCompanySettings: build.mutation<CompanySettingsBody, { companyId: number; body: UpdateCompanySettingsRequest }>({
      query: ({ companyId, body }) => ({ url: companyPath(companyId, '/settings'), method: 'PUT', body }),
      async onQueryStarted({ companyId }, { dispatch, queryFulfilled }) {
        try {
          const { data } = await queryFulfilled
          dispatch(companySettingsApi.util.upsertQueryData('getCompanySettings', companyId, data))
        } catch {
          // El error lo maneja la pantalla.
        }
      },
    }),
  }),
})

export const { useGetCompanySettingsQuery, useUpdateCompanySettingsMutation } = companySettingsApi
