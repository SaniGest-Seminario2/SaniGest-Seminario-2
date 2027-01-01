import { useLocation, useParams } from 'react-router'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { useInvoicesAccess } from '@/hooks/access/invoicesAccess'
import { RECEIPT_TYPE_LABELS } from '@/types/documents'
import { isAnnulled } from '@/services/invoices/creditNotes'
import { LedgerStatusBadge } from '@/components/shared-ledger/LedgerStatusBadge'
import { Indicators } from '@/components/common/Indicators'
import { RecordStatus } from '@/components/common/RecordStatus'
import { featureFlags } from '@/shared/config/env'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { toCents } from '@/shared/lib/decimal'
import { formatMoney } from '@/shared/lib/money'
import { listPathFrom } from '@/shared/lib/recordNavigation'
import { Badge, BackLink, Button, DetailList, PageHeader, Panel } from '@/components/ui'
import { useGetSaleQuery } from '@/apis/sales/salesApi'
import { PAYMENT_CONDITION_LABELS, type Sale } from '@/types/sales'
import { BACK_TO_SALES, MOCK_LINK_HINT, NOT_A_SALE, MOCK_BADGE, SALES_TITLE } from '@/constants/sales'
import { SalesGuard } from '@/components/sales/SalesGuard'
import ledger from '@/components/shared-ledger/Ledger.module.css'
import { translator } from '@/shared/i18n'

const t = translator('sales')
const doc = translator('documents')

export function SaleDetailRoute() {
  const { invoiceId = '' } = useParams()
  return <SalesGuard><SaleDetailPage key={invoiceId} invoiceId={invoiceId} /></SalesGuard>
}

/**
 * A sale's record (the mockup's `.factura-panel`) when the invoice's cannot be opened: without `INVOICES_READ` or with
 * the mock (its invoices do not exist in billing-service). Only header and amounts, without lines.
 */
function SaleDetailPage({ invoiceId }: { invoiceId: string }) {
  const companyId = useActiveCompanyId() as number
  const { state } = useLocation()
  const listPath = listPathFrom(state, '/sales')
  const { data, error, isFetching, refetch } = useGetSaleQuery({ companyId, invoiceId }, { refetchOnMountOrArgChange: true })
  return (
    <>
      <PageHeader nested title={SALES_TITLE} />
      {data && !error
        ? <SaleCard sale={data} listPath={listPath} />
        : <RecordStatus error={isFetching ? undefined : error} listPath={listPath} onRetry={() => void refetch()} notFoundText={NOT_A_SALE} />}
    </>
  )
}

function SaleCard({ sale, listPath }: { sale: Sale; listPath: string }) {
  const { canRead: canReadInvoices } = useInvoicesAccess()
  return (
    <Panel as="article" className={ledger.panel} aria-label={t('sale', { number: sale.number })}>
      <BackLink to={listPath}>{BACK_TO_SALES}</BackLink>
      <div className={ledger.header}>
        <h2>{sale.number} · {sale.customerName}</h2>
      </div>
      <div className={ledger.status}>
        <LedgerStatusBadge paymentStatus={sale.paymentStatus} daysOverdue={0} annulled={isAnnulled(sale)} />
        {featureFlags.mockSales && <Badge tone="info">{MOCK_BADGE}</Badge>}
      </div>
      <Indicators items={[
        { label: doc('total'), value: formatMoney(sale.total) },
        ...(toCents(sale.credited) > 0n ? [{ label: doc('credited'), value: formatMoney(sale.credited) }] : []),
        { label: doc('collected'), value: formatMoney(sale.collected) },
        { label: t('balance'), value: formatMoney(sale.balance) },
      ]} />
      <DetailList items={[
        { label: doc('number'), value: sale.number },
        { label: 'NCF', value: sale.ncf },
        { label: doc('receiptType'), value: RECEIPT_TYPE_LABELS[sale.receiptType] },
        { label: doc('customer'), value: sale.customerName },
        { label: doc('issueDate'), value: formatBusinessDate(sale.issueDate) },
        { label: doc('condition'), value: PAYMENT_CONDITION_LABELS[sale.paymentCondition] },
        // Without INVOICES_READ it is not offered; with the mock, disabled (the invoice does not exist).
        ...(featureFlags.mockSales && canReadInvoices
          ? [{ label: doc('invoice'), value: <Button variant="link" disabled title={MOCK_LINK_HINT}>{t('viewInvoice')}</Button> }]
          : []),
      ]} />
    </Panel>
  )
}
