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
import { Badge, Button, DetailList, LinkButton, PageHeader, Panel } from '@/shared/ui'
import { useGetSaleQuery } from './api/salesApi'
import { PAYMENT_CONDITION_LABELS, type Sale } from './model/types'
import { MOCK_BADGE, SALES_DESCRIPTION, SALES_TITLE } from './SalesListPage'
import { SalesGuard } from './SalesGuard'
import ledger from '@/features/shared-ledger/Ledger.module.css'

export const BACK_TO_SALES = 'Volver a ventas'
export const MOCK_LINK_HINT = 'Factura de prueba: no existe en Facturación'
export const NOT_A_SALE = 'Esta venta no existe o ya no está disponible.'

export function SaleDetailRoute() {
  const { invoiceId = '' } = useParams()
  return <SalesGuard><SaleDetailPage key={invoiceId} invoiceId={invoiceId} /></SalesGuard>
}

/**
 * Ficha de una venta (`.factura-panel` de la maqueta) cuando no se puede abrir la de la factura: sin `INVOICES_READ` o
 * con el mock (sus facturas no existen en billing-service). Solo cabecera e importes, sin líneas.
 */
function SaleDetailPage({ invoiceId }: { invoiceId: string }) {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { state } = useLocation()
  const listPath = listPathFrom(state, '/sales')
  const { data, error, isFetching, refetch } = useGetSaleQuery({ companyId, invoiceId }, { refetchOnMountOrArgChange: true })
  return (
    <>
      <PageHeader title={SALES_TITLE} description={SALES_DESCRIPTION} />
      {data && !error
        ? <SaleCard sale={data} listPath={listPath} />
        : <RecordStatus error={isFetching ? undefined : error} listPath={listPath} onRetry={() => void refetch()} notFoundText={NOT_A_SALE} />}
    </>
  )
}

function SaleCard({ sale: s, listPath }: { sale: Sale; listPath: string }) {
  const { canRead: canReadInvoices } = useInvoicesAccess()
  return (
    <Panel as="article" className={ledger.panel} aria-label={`Venta ${s.number}`}>
      <div className={ledger.header}>
        <h2>{s.number} · {s.customerName}</h2>
        <LinkButton to={listPath}>{BACK_TO_SALES}</LinkButton>
      </div>
      <div className={ledger.status}>
        <LedgerStatusBadge paymentStatus={s.paymentStatus} daysOverdue={0} annulled={isAnnulled(s)} />
        {featureFlags.mockSales && <Badge tone="info">{MOCK_BADGE}</Badge>}
      </div>
      <Indicators items={[
        { label: 'Total', value: formatMoney(s.total) },
        ...(toCents(s.credited) > 0n ? [{ label: 'Acreditado', value: formatMoney(s.credited) }] : []),
        { label: 'Cobrado', value: formatMoney(s.collected) },
        { label: 'Saldo', value: formatMoney(s.balance) },
      ]} />
      <DetailList items={[
        { label: 'Número', value: s.number },
        { label: 'NCF', value: s.ncf },
        { label: 'Tipo de comprobante', value: RECEIPT_TYPE_LABELS[s.receiptType] },
        { label: 'Cliente', value: s.customerName },
        { label: 'Fecha de emisión', value: formatBusinessDate(s.issueDate) },
        { label: 'Condición', value: PAYMENT_CONDITION_LABELS[s.paymentCondition] },
        // Sin INVOICES_READ no se ofrece; con el mock, deshabilitado (la factura no existe).
        ...(featureFlags.mockSales && canReadInvoices
          ? [{ label: 'Factura', value: <Button variant="link" disabled title={MOCK_LINK_HINT}>Ver factura</Button> }]
          : []),
      ]} />
    </Panel>
  )
}
