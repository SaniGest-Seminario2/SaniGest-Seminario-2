import { createSlice, type PayloadAction } from '@reduxjs/toolkit'

/**
 * The user's session. The access token lives only in memory (Redux): never in localStorage or sessionStorage,
 * where any injected script could read it, and never in logs. When the page is reloaded another one is obtained
 * from Keycloak.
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

/** Typed against the minimal slice of the state so that the API layer does not depend on the full store. */
export const selectAccessToken = (state: { auth: AuthState }): string | null => state.auth.accessToken
export const selectAuthStatus = (state: { auth: AuthState }): AuthState['status'] => state.auth.status
