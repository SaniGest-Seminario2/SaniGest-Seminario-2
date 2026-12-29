import { baseApi } from '@/shared/api'
import type { UserBody } from '@/shared/types/session'

export const profileApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    /** Solo cambia lo que se envía (docs/user-profile.md del backend); `phone: null` quita el teléfono. */
    updateMe: build.mutation<UserBody, { phone?: string | null; locale?: string }>({
      query: (body) => ({ url: '/users/me', method: 'PATCH', body }),
      invalidatesTags: (_result, error) => (error ? [] : ['Me']),
    }),
    /** Un 400 en `currentPassword` es una contraseña incorrecta; 429, demasiados intentos. No afecta a la sesión abierta. */
    changePassword: build.mutation<null, { currentPassword: string; newPassword: string }>({
      query: (body) => ({ url: '/users/me/password', method: 'POST', body }),
    }),
  }),
})

export const { useChangePasswordMutation, useUpdateMeMutation } = profileApi
