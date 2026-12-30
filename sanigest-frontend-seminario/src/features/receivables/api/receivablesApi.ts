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

/** The receivable after the collection: the server's balance, status and version; the collection is added to the history if it is shown. */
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
 * billing-service's accounts receivable and collections (the backend's docs/receivable-api.md; notes in ./contract.md). The
 * collection carries an `Idempotency-Key`: repeating it after a 504 does not duplicate it. It is not retried on its own.
 */
export const receivablesApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    /** Only the parameters with a value are sent: the server decides the default values. */
    getReceivables: build.query<ReceivablesPage, ReceivableListParams>({
      query: ({ companyId, ...params }) => ({
        url: companyPath(companyId, '/receivables'),
        params: Object.fromEntries(Object.entries(params).filter(([, v]) => v !== undefined && v !== '' && v !== 0 && v !== false)),
      }),
      providesTags: ['Receivable'],
    }),
    /** Aging of balances: one row per customer with a balance, from highest to lowest. */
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
    /** Balance of up to 100 customers: customer-service does not know the invoices, so it is requested separately. */
    getCustomerBalances: build.query<CustomerBalance[], { companyId: number; customerIds: readonly string[] }>({
      query: ({ companyId, customerIds }) => ({
        url: companyPath(companyId, '/receivables/customer-balances'), params: { customerIds: customerIds.join(',') },
      }),
      providesTags: ['Receivable'],
    }),
    /** Repeating it does not duplicate: the server skips the ones that already exist (same customer and number). */
    importOpeningReceivables: build.mutation<ImportResult, { companyId: number; rows: OpeningReceivable[]; validateOnly: boolean }>({
      query: ({ companyId, ...body }) => ({ url: companyPath(companyId, '/receivables/opening-balances/import'), method: 'POST', body }),
      invalidatesTags: (_result, _error, { validateOnly }) => (validateOnly ? [] : ['Receivable', 'Customer']),
    }),
    /** One a day per receivable: after a 504, repeating it does not send another email. With `includeOverdue` several receivables change. */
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
     * After the collection the receivable, the invoice's record (`balance`, `paymentStatus`) and the customer's
     * balance change. A rejection changed nothing; after a 504 it may have been recorded.
     */
    createPayment: build.mutation<CreatePaymentResponse, ReceivableKey & { body: CreatePaymentRequest; idempotencyKey: string }>({
      query: ({ companyId, invoiceId, body, idempotencyKey }) => ({
        url: companyPath(companyId, `/invoices/${encodeURIComponent(invoiceId)}/payments`),
        method: 'POST', body, headers: { 'Idempotency-Key': idempotencyKey },
      }),
      invalidatesTags: (_result, error) => (error && !isUncertainWrite(error) ? [] : ['Receivable', 'Invoice', 'Customer', 'Movement', 'CashSession']),
      // The detail reflects the collection with the response, before the re-reads of what was invalidated arrive.
      async onQueryStarted({ companyId, invoiceId }, { dispatch, queryFulfilled }) {
        try {
          const { data } = await queryFulfilled
          dispatch(receivablesApi.util.updateQueryData('getReceivable', { companyId, invoiceId }, (draft) => applyPayment(draft, data)))
        } catch {
          // The modal shows the error.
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
