import { useState } from 'react'
import { Link } from 'react-router'
import { useReceivablesAccess } from '@/hooks/access/receivablesAccess'
import { CustomerBalanceField } from '@/components/customers/CustomerBalanceField'
import { NO_ACCOUNTS, NO_RECEIVABLES_ACCESS } from '@/constants/customers'
import { isAnnulled } from '@/services/invoices/creditNotes'
import { LedgerStatusBadge } from '@/components/shared-ledger/LedgerStatusBadge'
import record from '@/components/common/record.module.css'
import { translator } from '@/shared/i18n'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import type { FromList } from '@/shared/lib/recordNavigation'
import { Alert, DataTable, Pagination, type Column } from '@/components/ui'
import { useGetReceivablesQuery } from '@/apis/receivables/receivablesApi'
import type { ReceivableSummary } from '@/types/receivables'

const t = translator('customers')
const doc = translator('documents')

const PAGE_SIZE = 10

type Customer = { companyId: number; customerId: string }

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
