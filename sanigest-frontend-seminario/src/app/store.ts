import { configureStore, createListenerMiddleware, isAnyOf } from '@reduxjs/toolkit'
import { authReducer, loggedOut, sessionExpired } from '@/features/auth/authSlice'
import { activeCompanyReducer, companyCleared, companySelected } from '@/features/company/activeCompanySlice'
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
