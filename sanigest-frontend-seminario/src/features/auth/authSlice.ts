import { createSlice, type PayloadAction } from '@reduxjs/toolkit'

/**
 * Sesión del usuario. El access token vive solo en memoria (Redux): nunca en localStorage ni sessionStorage, donde
 * cualquier script inyectado podría leerlo, y nunca en logs. Al recargar la página se obtiene otro desde Keycloak.
 */
export type AuthState = {
  accessToken: string | null
  status: 'idle' | 'authenticated' | 'expired'
}

const initialState: AuthState = { accessToken: null, status: 'idle' }

const authSlice = createSlice({
  name: 'auth',
  initialState,
  reducers: {
    tokenReceived(state, action: PayloadAction<string>) {
      state.accessToken = action.payload
      state.status = 'authenticated'
    },
    sessionExpired(state) {
      state.accessToken = null
      state.status = 'expired'
    },
    loggedOut(state) {
      state.accessToken = null
      state.status = 'idle'
    },
  },
})

export const { tokenReceived, sessionExpired, loggedOut } = authSlice.actions
export const authReducer = authSlice.reducer

/** Tipado contra la porción mínima del estado para que la capa de API no dependa del store completo. */
export const selectAccessToken = (state: { auth: AuthState }): string | null => state.auth.accessToken
export const selectAuthStatus = (state: { auth: AuthState }): AuthState['status'] => state.auth.status
