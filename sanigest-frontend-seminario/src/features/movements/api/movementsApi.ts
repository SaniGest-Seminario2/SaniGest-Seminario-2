import { baseApi, companyPath, isUncertainWrite } from '@/shared/api'
import type {
  AccountBalance, CreateMovementRequest, MoneyAccount, MovementDetail, MovementListParams, MovementsPageData, StartingBalance,
} from '../model/types'

/**
 * Ingresos y egresos de billing-service (docs/movement-api.md del backend; notas en ./contract.md). El alta lleva
 * `Idempotency-Key`: repetirla tras un 504 no la duplica. No se reintenta sola.
 */
export const movementsApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    /** Solo se envían los parámetros con valor: los valores por defecto los decide el servidor. */
    getMovements: build.query<MovementsPageData, MovementListParams>({
      query: ({ companyId, ...params }) => ({
        url: companyPath(companyId, '/movements'),
        params: Object.fromEntries(Object.entries(params).filter(([, v]) => v !== undefined && v !== '' && v !== 0)),
      }),
      providesTags: ['Movement'],
    }),
    /** Inmutable salvo el nombre de sus cuentas: no se invalida con las altas. */
    getMovement: build.query<MovementDetail, { companyId: number; id: string }>({
      query: ({ companyId, id }) => companyPath(companyId, `/movements/${encodeURIComponent(id)}`),
      providesTags: ['MoneyAccount'],
    }),
    /** Refresca el listado y su `summary`. Un rechazo no cambió nada; tras un 504 pudo registrarse. */
    createMovement: build.mutation<MovementDetail, { companyId: number; body: CreateMovementRequest; idempotencyKey: string }>({
      query: ({ companyId, body, idempotencyKey }) => ({
        url: companyPath(companyId, '/movements'), method: 'POST', body, headers: { 'Idempotency-Key': idempotencyKey },
      }),
      invalidatesTags: (_result, error) => (error && !isUncertainWrite(error) ? [] : ['Movement']),
    }),
    /** Activas e inactivas, por nombre. */
    getMoneyAccounts: build.query<MoneyAccount[], { companyId: number }>({
      query: ({ companyId }) => companyPath(companyId, '/money-accounts'),
      providesTags: ['MoneyAccount'],
    }),
    /** Todas las cuentas con sus saldos. Exige `FINANCE_READ`; la lista de arriba, no. */
    getAccountBalances: build.query<AccountBalance[], { companyId: number; from?: string; to?: string }>({
      query: ({ companyId, from, to }) => ({
        url: companyPath(companyId, '/money-accounts/balances'), params: { ...(from && { from }), ...(to && { to }) },
      }),
      providesTags: ['MoneyAccount', 'Movement'],
    }),
    /** Fija o corrige el saldo de partida: cambia también los saldos del listado. */
    setStartingBalance: build.mutation<AccountBalance, { companyId: number; id: string; body: StartingBalance }>({
      query: ({ companyId, id, body }) => ({
        url: companyPath(companyId, `/money-accounts/${encodeURIComponent(id)}/starting-balance`), method: 'PUT', body,
      }),
      invalidatesTags: (_result, error) => (error && !isUncertainWrite(error) ? [] : ['MoneyAccount', 'Movement']),
    }),
    /** Sin `id` crea la cuenta, siempre activa; con él la reemplaza. */
    saveMoneyAccount: build.mutation<MoneyAccount, { companyId: number; account: Omit<MoneyAccount, 'id'> & { id?: string } }>({
      query: ({ companyId, account: { id, name, type, active } }) => (id === undefined
        ? { url: companyPath(companyId, '/money-accounts'), method: 'POST', body: { name, type } }
        : { url: companyPath(companyId, `/money-accounts/${encodeURIComponent(id)}`), method: 'PUT', body: { name, type, active } }),
      invalidatesTags: (_result, error) => (error && !isUncertainWrite(error) ? [] : ['MoneyAccount']),
    }),
  }),
})

export const {
  useCreateMovementMutation, useGetAccountBalancesQuery, useGetMoneyAccountsQuery, useGetMovementQuery, useGetMovementsQuery,
  useSaveMoneyAccountMutation, useSetStartingBalanceMutation,
} = movementsApi
