import { baseApi, companyPath } from '@/apis/client'
import { isUncertainWrite } from '@/errors/apiError'
import type { AccountBalance, MoneyAccount, StartingBalance } from '@/types/moneyAccounts'

/** The company's cash, bank and card accounts (billing-service). Every payment uses one. */
export const moneyAccountsApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    /** Active and inactive: first the initial ones without a name of their own, then by name. */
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
    /** Without an `id` it creates the account, always active; with it, it replaces it. Only an initial one can go without a name. */
    saveMoneyAccount: build.mutation<MoneyAccount, { companyId: number; account: Omit<MoneyAccount, 'id' | 'nameCode'> & { id?: string } }>({
      query: ({ companyId, account: { id, name, type, active } }) => (id === undefined
        ? { url: companyPath(companyId, '/money-accounts'), method: 'POST', body: { name, type } }
        : { url: companyPath(companyId, `/money-accounts/${encodeURIComponent(id)}`), method: 'PUT', body: { name, type, active } }),
      invalidatesTags: (_result, error) => (error && !isUncertainWrite(error) ? [] : ['MoneyAccount']),
    }),
  }),
})

export const { useGetAccountBalancesQuery, useGetMoneyAccountsQuery, useSaveMoneyAccountMutation, useSetStartingBalanceMutation } = moneyAccountsApi
