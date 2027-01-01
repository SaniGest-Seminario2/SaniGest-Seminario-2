import type { AgingReport, AgingReportParams } from '@/services/shared-ledger/agingReport'
import type { ImportResult } from '@/services/data-import/importFile'
import { baseApi, companyPath } from '@/apis/client'
import { isUncertainWrite } from '@/errors/apiError'
import type { Schemas } from '@/types/api'
import { fromCents, subtractMoney, toCents } from '@/shared/lib/decimal'
import type {
  CreatePaymentRequest, CreatePaymentResponse, CustomerPaymentsPage, OpeningReceivable, ReceivableDetail, ReceivableListParams, ReceivablesPage, ReminderDay,
  ReminderSchedule, SentReminder,
} from '@/types/receivables'

/** The receivable after the collection: the server's balance, status and version; the collection is added to the history if it is shown. */
export function applyPayment(draft: ReceivableDetail, { payment, balance, ...rest }: CreatePaymentResponse): void {
  draft.collected = fromCents(toCents(draft.total) - toCents(draft.credited) - toCents(balance))
  draft.balance = balance
  draft.isrWithholdable = subtractMoney(draft.isrWithholdable, payment.isrWithheld)
  draft.itbisWithholdable = subtractMoney(draft.itbisWithholdable, payment.itbisWithheld)
  Object.assign(draft, rest)
  if (toCents(balance) === 0n) draft.daysOverdue = 0
  if (!draft.payments.some((existing) => existing.id === payment.id)) draft.payments.push(payment)
}

type ReceivableKey = { companyId: number; invoiceId: string }

/**
 * billing-service's accounts receivable and collections. The
 * collection carries an `Idempotency-Key`: repeating it after a 504 does not duplicate it. It is not retried on its own.
 */
export const receivablesApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    /** Only the parameters with a value are sent: the server decides the default values. */
    getReceivables: build.query<ReceivablesPage, ReceivableListParams>({
      query: ({ companyId, ...params }) => ({
        url: companyPath(companyId, '/receivables'),
        params: Object.fromEntries(Object.entries(params).filter(([, value]) => value !== undefined && value !== '' && value !== 0 && value !== false)),
      }),
      providesTags: ['Receivable'],
    }),
    /** Aging of balances: one row per customer with a balance, from highest to lowest. */
    getReceivablesByCustomer: build.query<AgingReport, AgingReportParams>({
      query: ({ companyId, ...params }) => ({ url: companyPath(companyId, '/receivables/by-customer'), params }),
      transformResponse: ({ items, ...rest }: Schemas['AgingPageBody.CustomerAgingBody']) => ({
        ...rest, items: items.map(({ customerId, customerName, ...amounts }) => ({ id: customerId, name: customerName, ...amounts })),
      }),
      providesTags: ['Receivable'],
    }),
    /** A customer's collections, from most recent to oldest. */
    getCustomerPayments: build.query<CustomerPaymentsPage, { companyId: number; customerId: string; page: number; size: number }>({
      query: ({ companyId, ...params }) => ({ url: companyPath(companyId, '/receivables/payments'), params }),
      providesTags: ['Receivable'],
    }),
    getReceivable: build.query<ReceivableDetail, ReceivableKey>({
      query: ({ companyId, invoiceId }) => companyPath(companyId, `/receivables/${encodeURIComponent(invoiceId)}`),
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
  useCreatePaymentMutation, useDeleteOpeningReceivableMutation, useGetCustomerPaymentsQuery, useGetReceivableQuery,
  useGetReceivablesByCustomerQuery, useGetReceivablesQuery, useImportOpeningReceivablesMutation, useSendCollectionReminderMutation,
  useGetReminderScheduleQuery, useUpdateReminderScheduleMutation,
} = receivablesApi
