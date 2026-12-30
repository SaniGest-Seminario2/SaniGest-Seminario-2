import { configureStore, createListenerMiddleware, isAnyOf, isRejectedWithValue } from '@reduxjs/toolkit'
import { authReducer, loggedOut, sessionExpired } from '@/features/auth/authSlice'
import { activeCompanyReducer, companyCleared, companySelected } from '@/features/company/activeCompanySlice'
import { isApiError } from '@/shared/api/apiResponse'
import { baseApi } from '@/shared/api/baseApi'

/** Factory so that each test has an isolated store. */
export function makeStore() {
  const listener = createListenerMiddleware()
  // RTK Query's cache is not separated by company or by user: it is emptied when the context changes so as
  // never to show data from another company or from the previous session.
  listener.startListening({
    matcher: isAnyOf(companySelected, companyCleared, loggedOut, sessionExpired),
    effect: (_action, listenerApi) => {
      listenerApi.dispatch(baseApi.util.resetApiState())
    },
  })

  // A 403 indicates that the cached permissions may be old (role change or suspension during the session): they are requested
  // again and the menu and the actions adjust without reloading. The 403 of the query itself is excluded: it would loop.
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
