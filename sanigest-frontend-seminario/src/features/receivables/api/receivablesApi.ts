import type { AgingReport, AgingReportParams, AgingRow } from '@/features/shared-ledger/model/agingReport'
import type { ImportResult } from '@/features/data-import/model/importer'
import { baseApi, companyPath, isUncertainWrite } from '@/shared/api'
import { fromCents, subtractMoney, toCents } from '@/shared/lib/decimal'
import type {
  CreatePaymentRequest, CreatePaymentResponse, CustomerBalance, OpeningReceivable, ReceivableDetail, ReceivableListParams, ReceivablesPage,
  ReminderDay, ReminderSchedule, SentReminder,
} from '../model/types'

type ReceivablesByParty = Omit<AgingReport, 'items'> & {
  items: (Omit<AgingRow, 'id' | 'name'> & { customerId: string; customerName: string })[]
}

/** La cuenta tras el cobro: saldo, estado y versión del servidor; el cobro se suma al historial si se muestra. */
export function applyPayment(draft: ReceivableDetail, { payment, balance, ...rest }: CreatePaymentResponse): void {
  draft.collected = fromCents(toCents(draft.total) - toCents(draft.credited) - toCents(balance))
  draft.balance = balance
  draft.isrWithholdable = subtractMoney(draft.isrWithholdable, payment.isrWithheld)
  draft.itbisWithholdable = subtractMoney(draft.itbisWithholdable, payment.itbisWithheld)
  Object.assign(draft, rest)
  if (toCents(balance) === 0n) draft.daysOverdue = 0
  if (!draft.payments.some((p) => p.id === payment.id)) draft.payments.push(payment)
}

type ReceivableKey = { companyId: number; invoiceId: string }

/**
 * Cuentas por cobrar y cobros de billing-service (docs/receivable-api.md del backend; notas en ./contract.md). El cobro lleva
 * `Idempotency-Key`: repetirlo tras un 504 no lo duplica. No se reintenta solo.
 */
export const receivablesApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    /** Solo se envían los parámetros con valor: los valores por defecto los decide el servidor. */
    getReceivables: build.query<ReceivablesPage, ReceivableListParams>({
      query: ({ companyId, ...params }) => ({
        url: companyPath(companyId, '/receivables'),
        params: Object.fromEntries(Object.entries(params).filter(([, v]) => v !== undefined && v !== '' && v !== 0 && v !== false)),
      }),
      providesTags: ['Receivable'],
    }),
    /** Antigüedad de saldos: una fila por cliente con saldo, de mayor a menor. */
    getReceivablesByCustomer: build.query<AgingReport, AgingReportParams>({
      query: ({ companyId, ...params }) => ({ url: companyPath(companyId, '/receivables/by-customer'), params }),
      transformResponse: ({ items, ...rest }: ReceivablesByParty) => ({
        ...rest, items: items.map(({ customerId, customerName, ...amounts }) => ({ id: customerId, name: customerName, ...amounts })),
      }),
      providesTags: ['Receivable'],
    }),
    getReceivable: build.query<ReceivableDetail, ReceivableKey>({
      query: ({ companyId, invoiceId }) => companyPath(companyId, `/receivables/${encodeURIComponent(invoiceId)}`),
      providesTags: ['Receivable'],
    }),
    /** Saldo de hasta 100 clientes: customer-service no conoce las facturas, así que se pide aparte. */
    getCustomerBalances: build.query<CustomerBalance[], { companyId: number; customerIds: readonly string[] }>({
      query: ({ companyId, customerIds }) => ({
        url: companyPath(companyId, '/receivables/customer-balances'), params: { customerIds: customerIds.join(',') },
      }),
      providesTags: ['Receivable'],
    }),
    /** Repetirla no duplica: el servidor omite los que ya existen (mismo cliente y número). */
    importOpeningReceivables: build.mutation<ImportResult, { companyId: number; rows: OpeningReceivable[]; validateOnly: boolean }>({
      query: ({ companyId, ...body }) => ({ url: companyPath(companyId, '/receivables/opening-balances/import'), method: 'POST', body }),
      invalidatesTags: (_result, _error, { validateOnly }) => (validateOnly ? [] : ['Receivable', 'Customer']),
    }),
    /** Uno al día por cuenta: tras un 504, repetirlo no envía otro correo. Con `includeOverdue` cambian varias cuentas. */
    sendCollectionReminder: build.mutation<SentReminder, ReceivableKey & { includeOverdue: boolean }>({
      query: ({ companyId, invoiceId, ...body }) => ({
        url: companyPath(companyId, `/receivables/${encodeURIComponent(invoiceId)}/reminders`), method: 'POST', body,
      }),
      invalidatesTags: ['Receivable'],
    }),
    getReminderSchedule: build.query<ReminderSchedule, { companyId: number }>({
      query: ({ companyId }) => companyPath(companyId, '/receivables/reminder-schedule'),
      providesTags: ['ReminderSchedule'],
    }),
    updateReminderSchedule: build.mutation<ReminderSchedule, { companyId: number; days: ReminderDay[] }>({
      query: ({ companyId, days }) => ({ url: companyPath(companyId, '/receivables/reminder-schedule'), method: 'PUT', body: { days } }),
      invalidatesTags: ['ReminderSchedule'],
    }),
    deleteOpeningReceivable: build.mutation<null, ReceivableKey>({
      query: ({ companyId, invoiceId }) => ({
        url: companyPath(companyId, `/receivables/opening-balances/${encodeURIComponent(invoiceId)}`), method: 'DELETE',
      }),
      invalidatesTags: ['Receivable', 'Customer'],
    }),
    /**
     * Tras el cobro cambian la cuenta, la ficha de la factura (`balance`, `paymentStatus`) y el saldo del cliente. Un
     * rechazo no cambió nada; tras un 504 pudo registrarse.
     */
    createPayment: build.mutation<CreatePaymentResponse, ReceivableKey & { body: CreatePaymentRequest; idempotencyKey: string }>({
      query: ({ companyId, invoiceId, body, idempotencyKey }) => ({
        url: companyPath(companyId, `/invoices/${encodeURIComponent(invoiceId)}/payments`),
        method: 'POST', body, headers: { 'Idempotency-Key': idempotencyKey },
      }),
      invalidatesTags: (_result, error) => (error && !isUncertainWrite(error) ? [] : ['Receivable', 'Invoice', 'Customer', 'Movement', 'CashSession']),
      // El detalle refleja el cobro con la respuesta, antes de que lleguen las relecturas de lo invalidado.
      async onQueryStarted({ companyId, invoiceId }, { dispatch, queryFulfilled }) {
        try {
          const { data } = await queryFulfilled
          dispatch(receivablesApi.util.updateQueryData('getReceivable', { companyId, invoiceId }, (draft) => applyPayment(draft, data)))
        } catch {
          // El error lo muestra el modal.
        }
      },
    }),
  }),
})

export const {
  useCreatePaymentMutation, useDeleteOpeningReceivableMutation, useGetCustomerBalancesQuery, useGetReceivableQuery,
  useGetReceivablesByCustomerQuery, useGetReceivablesQuery, useImportOpeningReceivablesMutation, useSendCollectionReminderMutation,
  useGetReminderScheduleQuery, useUpdateReminderScheduleMutation,
} = receivablesApi
