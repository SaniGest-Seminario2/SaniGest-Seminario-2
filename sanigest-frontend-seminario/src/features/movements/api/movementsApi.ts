import { baseApi, companyPath, isApiError, isUncertainWrite, type ApiError } from '@/shared/api'
import { translator } from '@/shared/i18n'
import { downloadFile } from '@/shared/lib/download'
import { localizedCsv } from '../model/exportCsv'
import type {
  AccountBalance, CreateMovementRequest, MoneyAccount, MovementDetail, MovementListParams, MovementsPageData, StartingBalance,
} from '../model/types'

export const CSV_FILE = `${translator('movements')('csvFile')}.csv`

/** Subir o bajar 5 MB con una conexión lenta tarda más que una petición normal. */
const FILE_TIMEOUT_MS = 60_000

/** Solo los parámetros con valor: los valores por defecto los decide el servidor. */
const withValue = (params: object) =>
  Object.fromEntries(Object.entries(params).filter(([, v]) => v !== undefined && v !== '' && v !== 0))

/** Un archivo llega tal cual; se envuelve como `ApiResponse` para compartir el manejo de errores, que sí lo son. */
const fileRequest = (url: string, params: Record<string, unknown> = {}) => ({
  url, params, timeout: FILE_TIMEOUT_MS,
  responseHandler: async (response: Response): Promise<unknown> =>
    (response.ok ? { success: true, message: '', data: await response.blob() } : response.json().catch(() => undefined)),
})

const isConflict = (error: unknown) => isApiError(error) && error.status === 409
const changed = (error: unknown) => !error || isUncertainWrite(error) || isConflict(error)

/** Descarga el archivo y no lo devuelve: un `Blob` no debe quedar en el store. */
function saved(result: { data?: unknown; error?: ApiError }, name: string): { data: null } | { error: ApiError } {
  if (result.error) return { error: result.error }
  downloadFile(name, result.data as Blob)
  return { data: null }
}

/**
 * Ingresos y egresos de billing-service (docs/movement-api.md del backend; notas en ./contract.md). El alta lleva
 * `Idempotency-Key`: repetirla tras un 504 no la duplica. No se reintenta sola.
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
    /** CSV de todo el filtro, armado por el servidor en español y traducido al guardarlo. 400 si supera el máximo de filas. */
    exportMovements: build.mutation<null, Omit<MovementListParams, 'page' | 'size'>>({
      queryFn: async ({ companyId, ...params }, _api, _extra, baseQuery) => {
        const result = await baseQuery(fileRequest(companyPath(companyId, '/movements/export'), withValue(params)))
        return saved(result.error ? result : { data: await localizedCsv(result.data as Blob) }, CSV_FILE)
      },
    }),
    /** Un 409 (ya anulado por otra persona) o un 504 obligan a releer. */
    voidMovement: build.mutation<MovementDetail, { companyId: number; id: string; reason: string }>({
      query: ({ companyId, id, reason }) => ({
        url: companyPath(companyId, `/movements/${encodeURIComponent(id)}/void`), method: 'POST', body: { reason },
      }),
      invalidatesTags: (_result, error) => (changed(error) ? ['Movement'] : []),
    }),
    /** El cuerpo es el archivo tal cual. Repetirla da el mismo resultado. */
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
  useAttachSupportMutation, useCreateMovementMutation, useDownloadSupportMutation, useExportMovementsMutation,
  useGetAccountBalancesQuery, useGetMoneyAccountsQuery, useGetMovementQuery, useGetMovementsQuery, useSaveMoneyAccountMutation,
  useSetStartingBalanceMutation, useVoidMovementMutation,
} = movementsApi
