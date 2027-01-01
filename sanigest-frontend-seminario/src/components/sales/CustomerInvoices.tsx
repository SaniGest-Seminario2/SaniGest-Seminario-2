import { useState } from 'react'
import { Link } from 'react-router'
import { TABLE_PAGE_SIZE } from '@/constants/pagination'
import { useSalesAccess } from '@/hooks/access/salesAccess'
import { NO_INVOICES, NO_SALES_ACCESS } from '@/constants/customers'
import { isAnnulled } from '@/services/invoices/creditNotes'
import { LedgerStatusBadge } from '@/components/shared-ledger/LedgerStatusBadge'
import record from '@/components/common/record.module.css'
import { translator } from '@/shared/i18n'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import type { FromList } from '@/shared/lib/recordNavigation'
import { PAYMENT_CONDITION_LABELS } from '@/types/documents'
import { Alert, DataTable, Pagination, type Column } from '@/components/ui'
import { useGetSalesQuery } from '@/apis/sales/salesApi'
import type { Sale } from '@/types/sales'

const t = translator('customers')
const doc = translator('documents')


type CustomerInvoicesProps = { companyId: number; customerId: string }

/** The customer's issued invoices, cash and on credit. */
export function CustomerInvoices(customer: CustomerInvoicesProps) {
  const { canRead } = useSalesAccess()
  return <div className={record.wide}>{canRead ? <CustomerInvoicesList {...customer} /> : <Alert variant="info">{NO_SALES_ACCESS}</Alert>}</div>
}

function CustomerInvoicesList({ companyId, customerId }: CustomerInvoicesProps) {
  const { canOpenInvoice } = useSalesAccess()
  const [page, setPage] = useState(0)
  const { data, error, isFetching, refetch } = useGetSalesQuery(
    { companyId, customerId, page, size: TABLE_PAGE_SIZE }, { refetchOnMountOrArgChange: true })
  const from: FromList = { from: `/customers/${customerId}?tab=invoices` }
  const columns: readonly Column<Sale>[] = [
    { key: 'number', header: doc('invoice'), render: (sale) => (canOpenInvoice ? <Link to={`/invoices/${sale.invoiceId}`} state={from}>{sale.number}</Link> : sale.number) },
    { key: 'date', header: doc('date'), render: (sale) => formatBusinessDate(sale.issueDate) },
    { key: 'condition', header: doc('condition'), render: (sale) => PAYMENT_CONDITION_LABELS[sale.paymentCondition] },
    { key: 'total', header: doc('total'), align: 'end', render: (sale) => formatMoney(sale.total) },
    { key: 'balance', header: t('balance'), align: 'end', render: (sale) => formatMoney(sale.balance) },
    { key: 'status', header: doc('status'), render: (sale) => <LedgerStatusBadge paymentStatus={sale.paymentStatus} daysOverdue={0} annulled={isAnnulled(sale)} /> },
  ]
  return (
    <DataTable caption={t('customerInvoices')} columns={columns} rows={data?.items} rowKey={(sale) => sale.invoiceId} loading={isFetching}
      error={error} onRetry={() => void refetch()} emptyState={<p>{NO_INVOICES}</p>}
      footer={data && <Pagination page={data} onPageChange={setPage} disabled={isFetching} />} />
  )
}
