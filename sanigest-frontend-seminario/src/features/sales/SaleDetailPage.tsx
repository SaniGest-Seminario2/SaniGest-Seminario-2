import { useLocation, useParams } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { useInvoicesAccess } from '@/features/invoices/model/invoicesAccess'
import { RECEIPT_TYPE_LABELS } from '@/features/invoices/model/types'
import { isAnnulled } from '@/features/invoices/model/creditNotes'
import { LedgerStatusBadge } from '@/features/shared-ledger/LedgerStatusBadge'
import { Indicators } from '@/shared/components/Indicators'
import { RecordStatus } from '@/shared/components/RecordStatus'
import { featureFlags } from '@/shared/config/env'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { toCents } from '@/shared/lib/decimal'
import { formatMoney } from '@/shared/lib/money'
import { listPathFrom } from '@/shared/lib/recordNavigation'
import { Badge, BackLink, Button, DetailList, PageHeader, Panel } from '@/shared/ui'
import { useGetSaleQuery } from './api/salesApi'
import { PAYMENT_CONDITION_LABELS, type Sale } from './model/types'
import { BACK_TO_SALES, MOCK_LINK_HINT, NOT_A_SALE, MOCK_BADGE, SALES_TITLE } from './model/texts'
import { SalesGuard } from './SalesGuard'
import ledger from '@/features/shared-ledger/Ledger.module.css'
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
  const companyId = useAppSelector(selectActiveCompanyId) as number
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

function SaleCard({ sale: s, listPath }: { sale: Sale; listPath: string }) {
  const { canRead: canReadInvoices } = useInvoicesAccess()
  return (
    <Panel as="article" className={ledger.panel} aria-label={t('sale', { number: s.number })}>
      <BackLink to={listPath}>{BACK_TO_SALES}</BackLink>
      <div className={ledger.header}>
        <h2>{s.number} · {s.customerName}</h2>
      </div>
      <div className={ledger.status}>
        <LedgerStatusBadge paymentStatus={s.paymentStatus} daysOverdue={0} annulled={isAnnulled(s)} />
        {featureFlags.mockSales && <Badge tone="info">{MOCK_BADGE}</Badge>}
      </div>
      <Indicators items={[
        { label: doc('total'), value: formatMoney(s.total) },
        ...(toCents(s.credited) > 0n ? [{ label: doc('credited'), value: formatMoney(s.credited) }] : []),
        { label: doc('collected'), value: formatMoney(s.collected) },
        { label: t('balance'), value: formatMoney(s.balance) },
      ]} />
      <DetailList items={[
        { label: doc('number'), value: s.number },
        { label: 'NCF', value: s.ncf },
        { label: doc('receiptType'), value: RECEIPT_TYPE_LABELS[s.receiptType] },
        { label: doc('customer'), value: s.customerName },
        { label: doc('issueDate'), value: formatBusinessDate(s.issueDate) },
        { label: doc('condition'), value: PAYMENT_CONDITION_LABELS[s.paymentCondition] },
        // Without INVOICES_READ it is not offered; with the mock, disabled (the invoice does not exist).
        ...(featureFlags.mockSales && canReadInvoices
          ? [{ label: doc('invoice'), value: <Button variant="link" disabled title={MOCK_LINK_HINT}>{t('viewInvoice')}</Button> }]
          : []),
      ]} />
    </Panel>
  )
}
