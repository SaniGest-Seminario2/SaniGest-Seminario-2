import type { ImportResult } from '@/features/data-import/model/importer'
import { baseApi, companyPath, isApiError, isUncertainWrite, type Page } from '@/shared/api'
import type { AccountMovement, AccountPeriod, LineStatus, Reconciliation, StatementLine, StatementRow } from '../model/types'

const base = (companyId: number, accountId: string) => companyPath(companyId, `/money-accounts/${encodeURIComponent(accountId)}/reconciliation`)
const linePath = ({ companyId, accountId, lineId }: LineArgs) => `${base(companyId, accountId)}/statement-lines/${encodeURIComponent(lineId)}/movements`
/** Un 409 (otra persona se adelantó) o un 504 obligan a releer; otro rechazo no cambió nada. */
const changed = (_result: unknown, error: unknown) =>
  (!error || isUncertainWrite(error) || (isApiError(error) && error.status === 409) ? ['Reconciliation' as const] : [])

type LineArgs = { companyId: number; accountId: string; lineId: string }

/** Conciliación bancaria de billing-service (docs/bank-reconciliation.md del backend). */
export const reconciliationApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    /** Registrar o anular un movimiento cambia lo que falta por conciliar. */
    getReconciliation: build.query<Reconciliation, AccountPeriod & { status?: LineStatus; page: number; size: number }>({
      query: ({ companyId, accountId, ...params }) => ({ url: base(companyId, accountId), params }),
      providesTags: ['Reconciliation', 'Movement'],
    }),
    getUnreconciledMovements: build.query<Page<AccountMovement>, AccountPeriod & { search?: string; page: number; size: number }>({
      query: ({ companyId, accountId, search, ...params }) => ({
        url: `${base(companyId, accountId)}/movements`, params: { ...params, ...(search && { search }) },
      }),
      providesTags: ['Reconciliation', 'Movement'],
    }),
    /** Repetirla no duplica: el servidor omite las líneas que ya tiene. */
    importStatement: build.mutation<ImportResult, { companyId: number; accountId: string; rows: StatementRow[]; validateOnly: boolean }>({
      query: ({ companyId, accountId, ...body }) => ({ url: `${base(companyId, accountId)}/statement-lines/import`, method: 'POST', body }),
      invalidatesTags: (_result, _error, { validateOnly }) => (validateOnly ? [] : ['Reconciliation']),
    }),
    /** Los movimientos deben sumar el importe de la línea. */
    reconcileLine: build.mutation<StatementLine, LineArgs & { movementIds: string[] }>({
      query: ({ movementIds, ...line }) => ({ url: linePath(line), method: 'PUT', body: { movementIds } }),
      invalidatesTags: changed,
    }),
    undoReconciliation: build.mutation<StatementLine, LineArgs>({
      query: (line) => ({ url: linePath(line), method: 'DELETE' }),
      invalidatesTags: changed,
    }),
    reconcileSuggested: build.mutation<{ count: number }, AccountPeriod>({
      query: ({ companyId, accountId, from, to }) => ({ url: `${base(companyId, accountId)}/suggestions`, method: 'POST', body: { from, to } }),
      invalidatesTags: changed,
    }),
    /** Elimina las líneas sin conciliar del período. */
    deleteStatementLines: build.mutation<{ count: number }, AccountPeriod>({
      query: ({ companyId, accountId, from, to }) => ({ url: `${base(companyId, accountId)}/statement-lines`, method: 'DELETE', params: { from, to } }),
      invalidatesTags: changed,
    }),
  }),
})

export const {
  useDeleteStatementLinesMutation, useGetReconciliationQuery, useGetUnreconciledMovementsQuery, useImportStatementMutation,
  useReconcileLineMutation, useReconcileSuggestedMutation, useUndoReconciliationMutation,
} = reconciliationApi
