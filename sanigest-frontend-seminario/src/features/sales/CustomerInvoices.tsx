import { useState } from 'react'
import { Link } from 'react-router'
import { useSalesAccess } from '@/features/access/salesAccess'
import { NO_INVOICES, NO_SALES_ACCESS } from '@/features/customers/model/texts'
import { isAnnulled } from '@/features/invoices/model/creditNotes'
import { LedgerStatusBadge } from '@/features/shared-ledger/LedgerStatusBadge'
import record from '@/shared/components/record.module.css'
import { translator } from '@/shared/i18n'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import type { FromList } from '@/shared/lib/recordNavigation'
import { PAYMENT_CONDITION_LABELS } from '@/shared/types/documents'
import { Alert, DataTable, Pagination, type Column } from '@/shared/ui'
import { useGetSalesQuery } from './api/salesApi'
import type { Sale } from './model/types'

const t = translator('customers')
const doc = translator('documents')

const PAGE_SIZE = 10

type Customer = { companyId: number; customerId: string }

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
