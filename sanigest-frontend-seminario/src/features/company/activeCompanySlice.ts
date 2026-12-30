import { createSlice, type PayloadAction } from '@reduxjs/toolkit'

/** Active company: it decides the `companyId` of the `/companies/{id}/...` routes. It is an integer > 0. */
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
      // An invalid id is a programming error: it is detected on dispatch, not when building the URL.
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
