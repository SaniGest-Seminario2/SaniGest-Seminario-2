import { createSlice, type PayloadAction } from '@reduxjs/toolkit'

/** Empresa activa: decide el `companyId` de las rutas `/companies/{id}/...`. Es un entero > 0. */
export type ActiveCompanyState = {
  companyId: number | null
}

const initialState: ActiveCompanyState = { companyId: null }

const activeCompanySlice = createSlice({
  name: 'activeCompany',
  initialState,
  reducers: {
    companySelected: {
      reducer(state, action: PayloadAction<number>) {
        state.companyId = action.payload
      },
      // Un id inválido es un error de programación: se detecta al despachar, no al construir la URL.
      prepare(id: number) {
        if (!Number.isInteger(id) || id <= 0) {
          throw new Error('companySelected: el id de empresa debe ser un entero positivo')
        }
        return { payload: id }
      },
    },
    companyCleared(state) {
      state.companyId = null
    },
  },
})

export const { companySelected, companyCleared } = activeCompanySlice.actions
export const activeCompanyReducer = activeCompanySlice.reducer

export const selectActiveCompanyId = (state: { activeCompany: ActiveCompanyState }): number | null =>
  state.activeCompany.companyId
