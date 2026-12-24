import { configureStore, createListenerMiddleware, isAnyOf, isRejectedWithValue } from '@reduxjs/toolkit'
import { authReducer, loggedOut, sessionExpired } from '@/features/auth/authSlice'
import { activeCompanyReducer, companyCleared, companySelected } from '@/features/company/activeCompanySlice'
import { isApiError } from '@/shared/api/apiResponse'
import { baseApi } from '@/shared/api/baseApi'

/** Fábrica para que cada test tenga un store aislado. */
export function makeStore() {
  const listener = createListenerMiddleware()
  // La caché de RTK Query no está separada por empresa ni por usuario: se vacía al cambiar de contexto para no
  // mostrar nunca datos de otra empresa o de la sesión anterior.
  listener.startListening({
    matcher: isAnyOf(companySelected, companyCleared, loggedOut, sessionExpired),
    effect: (_action, listenerApi) => {
      listenerApi.dispatch(baseApi.util.resetApiState())
    },
  })

  // Un 403 indica que los permisos en caché pueden estar viejos (cambio de rol o suspensión durante la sesión): se
  // vuelven a pedir y el menú y las acciones se ajustan sin recargar. El 403 de la propia consulta se excluye: haría un bucle.
  listener.startListening({
    matcher: isRejectedWithValue,
    effect: (action, listenerApi) => {
      const { payload, meta } = action as { payload: unknown; meta: { arg?: { endpointName?: string } } }
      if (isApiError(payload) && payload.status === 403 && meta.arg?.endpointName !== 'getMyPermissions') {
        listenerApi.dispatch(baseApi.util.invalidateTags(['Permissions']))
      }
    },
  })

  return configureStore({
    reducer: {
      auth: authReducer,
      activeCompany: activeCompanyReducer,
      [baseApi.reducerPath]: baseApi.reducer,
    },
    middleware: (getDefault) => getDefault().prepend(listener.middleware).concat(baseApi.middleware),
  })
}

export type AppStore = ReturnType<typeof makeStore>
export type RootState = ReturnType<AppStore['getState']>
export type AppDispatch = AppStore['dispatch']

export const store: AppStore = makeStore()
