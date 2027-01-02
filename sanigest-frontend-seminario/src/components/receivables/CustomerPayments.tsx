import { useState } from 'react'
import { Link } from 'react-router'
import { TABLE_PAGE_SIZE } from '@/constants/pagination'
import { useGetCustomerPaymentsQuery } from '@/apis/receivables/receivablesApi'
import record from '@/components/common/record.module.css'
import { paymentColumns } from '@/components/shared-ledger/paymentColumns'
import ledger from '@/components/shared-ledger/Ledger.module.css'
import { Alert, DataTable, Pagination, type Column } from '@/components/ui'
import { NO_RECEIVABLES_ACCESS } from '@/constants/customers'
import { NO_PAYMENTS_ACCESS } from '@/constants/receivables'
import { useReceivablesAccess } from '@/hooks/access/receivablesAccess'
import { translator } from '@/shared/i18n'
import type { FromList } from '@/shared/lib/recordNavigation'
import type { CustomerPayment } from '@/types/receivables'

const t = translator('customers')
const doc = translator('documents')
const receivables = translator('receivables')


type CustomerPaymentsProps = { companyId: number; customerId: string }

/** What the customer has paid of their credit invoices, from most recent to oldest. */
export function CustomerPayments(customer: CustomerPaymentsProps) {
  const { canRead, canReadPayments } = useReceivablesAccess()
  return (
    <div className={record.wide}>
      {canReadPayments
        ? <><p>{t('paymentsText')}</p><CustomerPaymentsList {...customer} /></>
        : <Alert variant="info">{canRead ? NO_PAYMENTS_ACCESS : NO_RECEIVABLES_ACCESS}</Alert>}
    </div>
  )
}

function CustomerPaymentsList({ companyId, customerId }: CustomerPaymentsProps) {
  const [page, setPage] = useState(0)
  const { data, error, isFetching, refetch } = useGetCustomerPaymentsQuery(
    { companyId, customerId, page, size: TABLE_PAGE_SIZE }, { refetchOnMountOrArgChange: true })
  const from: FromList = { from: `/customers/${customerId}?tab=payments` }
  const rows = data?.items.map(({ payment, ...invoice }) => ({ ...payment, ...invoice }))
  const [number, date, ...rest] = paymentColumns(receivables('receipt'), rows ?? [])
  const columns: readonly Column<CustomerPayment['payment'] & Omit<CustomerPayment, 'payment'>>[] = [
    number, date,
    { key: 'invoice', header: doc('invoice'), render: ({ invoiceId, invoiceNumber }) => <Link className={ledger.nowrap} to={`/receivables/${invoiceId}`} state={from}>{invoiceNumber}</Link> },
    // Who recorded it is in the detail of the invoice: here there is no room for it.
    ...rest.filter(({ key }) => key !== 'createdBy'),
  ]
  return (
    <DataTable caption={t('customerPayments')} columns={columns} rows={rows} rowKey={(payment) => payment.id} loading={isFetching}
      error={error} onRetry={() => void refetch()} emptyState={<p>{t('noPayments')}</p>}
      footer={data && <Pagination page={data} onPageChange={setPage} disabled={isFetching} />} />
  )
}
