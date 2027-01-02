import { useState } from 'react'
import { Link } from 'react-router'
import { TABLE_PAGE_SIZE } from '@/constants/pagination'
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


type StatementProps = { companyId: number; customerId: string }

/** The customer's balance and invoices on credit, the already paid ones too. */
export function CustomerStatement(customer: StatementProps) {
  const { canRead } = useReceivablesAccess()
  if (!canRead) return <div className={record.wide}><Alert variant="info">{NO_RECEIVABLES_ACCESS}</Alert></div>
  return (
    <>
      <CustomerBalanceField {...customer} />
      <div className={record.wide}><StatementAccounts {...customer} /></div>
    </>
  )
}

function StatementAccounts({ companyId, customerId }: StatementProps) {
  const [page, setPage] = useState(0)
  const { data, error, isFetching, refetch } = useGetReceivablesQuery(
    { companyId, customerId, includePaid: true, sort: '-dueDate', page, size: TABLE_PAGE_SIZE }, { refetchOnMountOrArgChange: true })
  const from: FromList = { from: `/customers/${customerId}?tab=statement` }
  const columns: readonly Column<ReceivableSummary>[] = [
    { key: 'number', header: doc('invoice'), render: (receivable) => <Link to={`/receivables/${receivable.invoiceId}`} state={from}>{receivable.invoiceNumber}</Link> },
    { key: 'issueDate', header: t('issued'), render: (receivable) => formatBusinessDate(receivable.issueDate) },
    { key: 'dueDate', header: t('due'), render: (receivable) => formatBusinessDate(receivable.dueDate) },
    { key: 'total', header: doc('total'), align: 'end', render: (receivable) => formatMoney(receivable.total) },
    { key: 'collected', header: doc('collected'), align: 'end', render: (receivable) => formatMoney(receivable.collected) },
    { key: 'balance', header: t('balance'), align: 'end', render: (receivable) => formatMoney(receivable.balance) },
    { key: 'status', header: doc('status'), render: (receivable) => <LedgerStatusBadge paymentStatus={receivable.paymentStatus} daysOverdue={receivable.daysOverdue} annulled={isAnnulled(receivable)} /> },
  ]
  return (
    <DataTable caption={t('creditInvoices')} columns={columns} rows={data?.items} rowKey={(receivable) => receivable.invoiceId} loading={isFetching}
      error={error} onRetry={() => void refetch()} emptyState={<p>{NO_ACCOUNTS}</p>}
      footer={data && <Pagination page={data} onPageChange={setPage} disabled={isFetching} />} />
  )
}
