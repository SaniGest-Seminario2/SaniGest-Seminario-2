import { useState } from 'react'
import { Link } from 'react-router'
import { useGetCustomerBalancesQuery, useGetReceivablesQuery } from '@/features/receivables/api/receivablesApi'
import { useReceivablesAccess } from '@/features/receivables/model/receivablesAccess'
import type { ReceivableSummary } from '@/features/receivables/model/types'
import { useGetSalesQuery } from '@/features/sales/api/salesApi'
import { useSalesAccess } from '@/features/sales/model/salesAccess'
import { PAYMENT_CONDITION_LABELS, type Sale } from '@/features/sales/model/types'
import { isAnnulled } from '@/features/invoices/model/creditNotes'
import { LedgerStatusBadge } from '@/features/shared-ledger/LedgerStatusBadge'
import record from '@/shared/components/record.module.css'
import { RecordField } from '@/shared/components/RecordTabs'
import { translator } from '@/shared/i18n'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import type { FromList } from '@/shared/lib/recordNavigation'
import { Alert, DataTable, Pagination, type Column } from '@/shared/ui'
import { NO_SALES_ACCESS, NO_RECEIVABLES_ACCESS, NO_INVOICES, NO_ACCOUNTS, BALANCE_ERROR } from './model/texts'

const t = translator('customers')
const common = translator('common')
const doc = translator('documents')

const PAGE_SIZE = 10

type Customer = { companyId: number; customerId: string }

/** What the customer owes on invoices issued on credit. It is only drawn with `RECEIVABLES_READ`. */
export function CustomerBalanceField({ companyId, customerId }: Customer) {
  const { canRead } = useReceivablesAccess()
  const { data, isError } = useGetCustomerBalancesQuery(
    { companyId, customerIds: [customerId] }, { skip: !canRead, refetchOnMountOrArgChange: true })
  if (!canRead) return null
  const balance = data?.[0]?.outstandingBalance
  return <RecordField label={common('outstandingBalance')} value={balance ? formatMoney(balance) : isError ? BALANCE_ERROR : common('loading')} />
}

/** The customer's issued invoices, cash and on credit. */
export function CustomerInvoices(customer: Customer) {
  const { canRead } = useSalesAccess()
  return <div className={record.wide}>{canRead ? <Invoices {...customer} /> : <Alert variant="info">{NO_SALES_ACCESS}</Alert>}</div>
}

function Invoices({ companyId, customerId }: Customer) {
  const { canOpenInvoice } = useSalesAccess()
  const [page, setPage] = useState(0)
  const { data, error, isFetching, refetch } = useGetSalesQuery(
    { companyId, customerId, page, size: PAGE_SIZE }, { refetchOnMountOrArgChange: true })
  const from: FromList = { from: `/customers/${customerId}?tab=invoices` }
  const columns: readonly Column<Sale>[] = [
    { key: 'number', header: doc('invoice'), render: (s) => (canOpenInvoice ? <Link to={`/invoices/${s.invoiceId}`} state={from}>{s.number}</Link> : s.number) },
    { key: 'date', header: doc('date'), render: (s) => formatBusinessDate(s.issueDate) },
    { key: 'condition', header: doc('condition'), render: (s) => PAYMENT_CONDITION_LABELS[s.paymentCondition] },
    { key: 'total', header: doc('total'), align: 'end', render: (s) => formatMoney(s.total) },
    { key: 'balance', header: t('balance'), align: 'end', render: (s) => formatMoney(s.balance) },
    { key: 'status', header: doc('status'), render: (s) => <LedgerStatusBadge paymentStatus={s.paymentStatus} daysOverdue={0} annulled={isAnnulled(s)} /> },
  ]
  return (
    <DataTable caption={t('customerInvoices')} columns={columns} rows={data?.items} rowKey={(s) => s.invoiceId} loading={isFetching}
      error={error} onRetry={() => void refetch()} emptyState={<p>{NO_INVOICES}</p>}
      footer={data && <Pagination page={data} onPageChange={setPage} disabled={isFetching} />} />
  )
}

/** The customer's balance and invoices on credit, the already paid ones too. */
export function CustomerStatement(customer: Customer) {
  const { canRead } = useReceivablesAccess()
  if (!canRead) return <div className={record.wide}><Alert variant="info">{NO_RECEIVABLES_ACCESS}</Alert></div>
  return (
    <>
      <CustomerBalanceField {...customer} />
      <div className={record.wide}><Accounts {...customer} /></div>
    </>
  )
}

function Accounts({ companyId, customerId }: Customer) {
  const [page, setPage] = useState(0)
  const { data, error, isFetching, refetch } = useGetReceivablesQuery(
    { companyId, customerId, includePaid: true, sort: '-dueDate', page, size: PAGE_SIZE }, { refetchOnMountOrArgChange: true })
  const from: FromList = { from: `/customers/${customerId}?tab=statement` }
  const columns: readonly Column<ReceivableSummary>[] = [
    { key: 'number', header: doc('invoice'), render: (r) => <Link to={`/receivables/${r.invoiceId}`} state={from}>{r.invoiceNumber}</Link> },
    { key: 'issueDate', header: t('issued'), render: (r) => formatBusinessDate(r.issueDate) },
    { key: 'dueDate', header: t('due'), render: (r) => formatBusinessDate(r.dueDate) },
    { key: 'total', header: doc('total'), align: 'end', render: (r) => formatMoney(r.total) },
    { key: 'collected', header: doc('collected'), align: 'end', render: (r) => formatMoney(r.collected) },
    { key: 'balance', header: t('balance'), align: 'end', render: (r) => formatMoney(r.balance) },
    { key: 'status', header: doc('status'), render: (r) => <LedgerStatusBadge paymentStatus={r.paymentStatus} daysOverdue={r.daysOverdue} annulled={isAnnulled(r)} /> },
  ]
  return (
    <DataTable caption={t('creditInvoices')} columns={columns} rows={data?.items} rowKey={(r) => r.invoiceId} loading={isFetching}
      error={error} onRetry={() => void refetch()} emptyState={<p>{NO_ACCOUNTS}</p>}
      footer={data && <Pagination page={data} onPageChange={setPage} disabled={isFetching} />} />
  )
}
