import { baseApi, companyPath, isApiError, isUncertainWrite } from '@/shared/api'
import { FILE_TIMEOUT_MS, fileRequest, saved, withValue } from '@/shared/api/files'
import { locale, translator } from '@/shared/i18n'
import type {
  AccountBalance, CreateMovementRequest, MoneyAccount, MovementDetail, MovementListParams, MovementsPageData, StartingBalance,
} from '../model/types'

export const CSV_FILE = `${translator('movements')('csvFile')}.csv`

const isConflict = (error: unknown) => isApiError(error) && error.status === 409
const changed = (error: unknown) => !error || isUncertainWrite(error) || isConflict(error)

/**
 * billing-service's income and expenses (the backend's docs/movement-api.md; notes in ./contract.md). The
 * creation carries an `Idempotency-Key`: repeating it after a 504 does not duplicate it. It is not retried on its
 * own.
 */
export const movementsApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    getMovements: build.query<MovementsPageData, MovementListParams>({
      query: ({ companyId, ...params }) => ({
        url: companyPath(companyId, '/movements'),
        params: withValue(params),
      }),
      providesTags: ['Movement'],
    }),
    getMovement: build.query<MovementDetail, { companyId: number; id: string }>({
      query: ({ companyId, id }) => companyPath(companyId, `/movements/${encodeURIComponent(id)}`),
      providesTags: (_result, _error, { id }) => ['MoneyAccount', { type: 'Movement', id }],
    }),
    /** CSV of the whole filter, built by the server in the screen's language. 400 if it exceeds the maximum rows. */
    exportMovements: build.mutation<null, Omit<MovementListParams, 'page' | 'size'>>({
      queryFn: async ({ companyId, ...params }, _api, _extra, baseQuery) => {
        const query = { ...withValue(params), language: locale }
        return saved(await baseQuery(fileRequest(companyPath(companyId, '/movements/export'), query)), CSV_FILE)
      },
    }),
    /** A 409 (already voided by someone else) or a 504 force reading again. */
    voidMovement: build.mutation<MovementDetail, { companyId: number; id: string; reason: string }>({
      query: ({ companyId, id, reason }) => ({
        url: companyPath(companyId, `/movements/${encodeURIComponent(id)}/void`), method: 'POST', body: { reason },
      }),
      invalidatesTags: (_result, error) => (changed(error) ? ['Movement'] : []),
    }),
    /** The body is the file as is. Repeating it gives the same result. */
    attachSupport: build.mutation<MovementDetail, { companyId: number; id: string; file: File }>({
      query: ({ companyId, id, file }) => ({
        url: companyPath(companyId, `/movements/${encodeURIComponent(id)}/support`), method: 'PUT', body: file,
        headers: { 'Content-Type': file.type }, params: { fileName: file.name }, timeout: FILE_TIMEOUT_MS,
      }),
      invalidatesTags: (_result, error, { id }) => (changed(error) ? [{ type: 'Movement', id }] : []),
    }),
    downloadSupport: build.mutation<null, { companyId: number; id: string; fileName: string }>({
      queryFn: async ({ companyId, id, fileName }, _api, _extra, baseQuery) =>
        saved(await baseQuery(fileRequest(companyPath(companyId, `/movements/${encodeURIComponent(id)}/support`))), fileName),
    }),
    /** Refreshes the list and its `summary`. A rejection changed nothing; after a 504 it may have been recorded. */
    createMovement: build.mutation<MovementDetail, { companyId: number; body: CreateMovementRequest; idempotencyKey: string }>({
      query: ({ companyId, body, idempotencyKey }) => ({
        url: companyPath(companyId, '/movements'), method: 'POST', body, headers: { 'Idempotency-Key': idempotencyKey },
      }),
      invalidatesTags: (_result, error) => (error && !isUncertainWrite(error) ? [] : ['Movement']),
    }),
    /** Active and inactive, by name. */
    getMoneyAccounts: build.query<MoneyAccount[], { companyId: number }>({
      query: ({ companyId }) => companyPath(companyId, '/money-accounts'),
      providesTags: ['MoneyAccount'],
    }),
    /** All the accounts with their balances. It requires `FINANCE_READ`; the list above does not. */
    getAccountBalances: build.query<AccountBalance[], { companyId: number; from?: string; to?: string }>({
      query: ({ companyId, from, to }) => ({
        url: companyPath(companyId, '/money-accounts/balances'), params: { ...(from && { from }), ...(to && { to }) },
      }),
      providesTags: ['MoneyAccount', 'Movement'],
    }),
    /** Sets or corrects the opening balance: it also changes the list's balances. */
    setStartingBalance: build.mutation<AccountBalance, { companyId: number; id: string; body: StartingBalance }>({
      query: ({ companyId, id, body }) => ({
        url: companyPath(companyId, `/money-accounts/${encodeURIComponent(id)}/starting-balance`), method: 'PUT', body,
      }),
      invalidatesTags: (_result, error) => (error && !isUncertainWrite(error) ? [] : ['MoneyAccount', 'Movement']),
    }),
    /** Without an `id` it creates the account, always active; with it, it replaces it. */
    saveMoneyAccount: build.mutation<MoneyAccount, { companyId: number; account: Omit<MoneyAccount, 'id'> & { id?: string } }>({
      query: ({ companyId, account: { id, name, type, active } }) => (id === undefined
        ? { url: companyPath(companyId, '/money-accounts'), method: 'POST', body: { name, type } }
        : { url: companyPath(companyId, `/money-accounts/${encodeURIComponent(id)}`), method: 'PUT', body: { name, type, active } }),
      invalidatesTags: (_result, error) => (error && !isUncertainWrite(error) ? [] : ['MoneyAccount']),
    }),
  }),
})

export const {
  useAttachSupportMutation, useCreateMovementMutation, useDownloadSupportMutation, useExportMovementsMutation,
  useGetAccountBalancesQuery, useGetMoneyAccountsQuery, useGetMovementQuery, useGetMovementsQuery, useSaveMoneyAccountMutation,
  useSetStartingBalanceMutation, useVoidMovementMutation,
} = movementsApi
