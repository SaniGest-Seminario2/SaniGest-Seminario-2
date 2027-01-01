import type { ImportResult } from '@/services/data-import/importFile'
import { baseApi, companyPath } from '@/apis/client'
import { isApiError, isUncertainWrite } from '@/errors/apiError'
import type { Page, Schemas } from '@/types/api'
import type { AccountMovement, AccountPeriod, LineStatus, Reconciliation, StatementLine, StatementRow } from '@/types/reconciliation'

const statementPath = (companyId: number, accountId: string) => companyPath(companyId, `/money-accounts/${encodeURIComponent(accountId)}/reconciliation`)
const linePath = ({ companyId, accountId, lineId }: LineArgs) => `${statementPath(companyId, accountId)}/statement-lines/${encodeURIComponent(lineId)}/movements`
/** A 409 (someone else got there first) or a 504 force reading again; another rejection changed nothing. */
const mayHaveChanged = (_result: unknown, error: unknown) =>
  (!error || isUncertainWrite(error) || (isApiError(error) && error.status === 409) ? ['Reconciliation' as const] : [])

type LineArgs = { companyId: number; accountId: string; lineId: string }

/** billing-service's bank reconciliation (the backend's docs/bank-reconciliation.md). */
export const reconciliationApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    /** Recording or voiding a movement changes what is left to reconcile. */
    getReconciliation: build.query<Reconciliation, AccountPeriod & { status?: LineStatus; page: number; size: number }>({
      query: ({ companyId, accountId, ...params }) => ({ url: statementPath(companyId, accountId), params }),
      providesTags: ['Reconciliation', 'Movement'],
    }),
    getUnreconciledMovements: build.query<Page<AccountMovement>, AccountPeriod & { search?: string; page: number; size: number }>({
      query: ({ companyId, accountId, search, ...params }) => ({
        url: `${statementPath(companyId, accountId)}/movements`, params: { ...params, ...(search && { search }) },
      }),
      providesTags: ['Reconciliation', 'Movement'],
    }),
    /** Repeating it does not duplicate: the server skips the lines it already has. */
    importStatement: build.mutation<ImportResult, { companyId: number; accountId: string; rows: StatementRow[]; validateOnly: boolean }>({
      query: ({ companyId, accountId, ...body }) => ({ url: `${statementPath(companyId, accountId)}/statement-lines/import`, method: 'POST', body }),
      invalidatesTags: (_result, _error, { validateOnly }) => (validateOnly ? [] : ['Reconciliation']),
    }),
    /** The movements must add up to the line's amount. */
    reconcileLine: build.mutation<StatementLine, LineArgs & { movementIds: string[] }>({
      query: ({ movementIds, ...line }) => ({ url: linePath(line), method: 'PUT', body: { movementIds } }),
      invalidatesTags: mayHaveChanged,
    }),
    undoReconciliation: build.mutation<StatementLine, LineArgs>({
      query: (line) => ({ url: linePath(line), method: 'DELETE' }),
      invalidatesTags: mayHaveChanged,
    }),
    reconcileSuggested: build.mutation<Schemas['ReconciliationBody.Count'], AccountPeriod>({
      query: ({ companyId, accountId, from, to }) => ({ url: `${statementPath(companyId, accountId)}/suggestions`, method: 'POST', body: { from, to } }),
      invalidatesTags: mayHaveChanged,
    }),
    /** Deletes the period's unreconciled lines. */
    deleteStatementLines: build.mutation<Schemas['ReconciliationBody.Count'], AccountPeriod>({
      query: ({ companyId, accountId, from, to }) => ({ url: `${statementPath(companyId, accountId)}/statement-lines`, method: 'DELETE', params: { from, to } }),
      invalidatesTags: mayHaveChanged,
    }),
  }),
})

export const {
  useDeleteStatementLinesMutation, useGetReconciliationQuery, useGetUnreconciledMovementsQuery, useImportStatementMutation,
  useReconcileLineMutation, useReconcileSuggestedMutation, useUndoReconciliationMutation,
} = reconciliationApi
