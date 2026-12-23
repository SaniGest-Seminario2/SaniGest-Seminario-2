import { useState } from 'react'
import { useLocation, useParams } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { Indicators } from '@/shared/components/Indicators'
import { RecordStatus } from '@/shared/components/RecordStatus'
import { useToast } from '@/shared/components/Toast'
import { featureFlags } from '@/shared/config/env'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import { listPathFrom, type FromList } from '@/shared/lib/recordNavigation'
import { useGetInvoiceQuery } from '@/features/invoices/api/invoicesApi'
import { useInvoicesAccess } from '@/features/invoices/model/invoicesAccess'
import { isApiError } from '@/shared/api'
import { Actions, Alert, Button, DataTable, DetailList, EmptyState, LinkButton, PageHeader, Panel, type Column } from '@/shared/ui'
import { useGetReceivableQuery } from './api/receivablesApi'
import { MOCK_LINK_HINT, NO_INVOICES_ACCESS } from './InvoiceLink'
import { hasBalance } from './model/aging'
import { useReceivablesAccess } from './model/receivablesAccess'
import { PAYMENT_METHOD_LABELS, type Payment, type ReceivableDetail } from './model/types'
import { ReceivableStatusBadge } from './ReceivableStatusBadge'
import { registeredToast } from './model/texts'
import { RECEIVABLES_DESCRIPTION, RECEIVABLES_TITLE } from './ReceivablesListPage'
import { ReceivablesGuard } from './ReceivablesGuard'
import { ALREADY_PAID, RegisterPaymentModal } from './RegisterPaymentModal'
import styles from './Receivables.module.css'

export const NO_PAYMENTS = 'Aún no hay cobros registrados'
export const NO_PAYMENTS_ACCESS = 'No tienes acceso al historial de cobros.'
/** 404 del backend: no existe, es borrador, de contado o de otra empresa. */
export const NOT_A_RECEIVABLE = 'No es una cuenta por cobrar'

export function ReceivableDetailRoute() {
  const { invoiceId = '' } = useParams()
  return <ReceivablesGuard><ReceivableDetailPage key={invoiceId} invoiceId={invoiceId} /></ReceivablesGuard>
}

function ReceivableDetailPage({ invoiceId }: { invoiceId: string }) {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { state } = useLocation()
  const listPath = listPathFrom(state, '/receivables')
  const { data, error, isFetching, refetch } = useGetReceivableQuery({ companyId, invoiceId }, { refetchOnMountOrArgChange: true })
  return (
    <>
      <PageHeader title={RECEIVABLES_TITLE} description={RECEIVABLES_DESCRIPTION} />
      {data && !error
        ? <ReceivableCard receivable={data} listPath={listPath} />
        : !isFetching && isApiError(error) && error.status === 404
          ? <NotAReceivable invoiceId={invoiceId} listPath={listPath} />
          : <RecordStatus error={isFetching ? undefined : error} listPath={listPath} onRetry={() => void refetch()}
              notFoundText={NOT_A_RECEIVABLE} />}
    </>
  )
}

/** El id puede ser una factura de contado o un borrador: si existe en facturación, se ofrece su ficha. */
function NotAReceivable({ invoiceId, listPath }: { invoiceId: string; listPath: string }) {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { canRead: canReadInvoices } = useInvoicesAccess()
  const { data: invoice } = useGetInvoiceQuery({ companyId, id: invoiceId }, { skip: !canReadInvoices || featureFlags.mockReceivables })
  return (
    <Panel as="article" className={styles.panel}>
      <EmptyState title={NOT_A_RECEIVABLE} action={
        <Actions>
          {invoice && <LinkButton to={`/invoices/${invoiceId}`}>Ver factura</LinkButton>}
          <LinkButton to={listPath}>Volver al listado</LinkButton>
        </Actions>
      } />
    </Panel>
  )
}

const PAYMENT_COLUMNS: readonly Column<Payment>[] = [
  { key: 'number', header: 'Recibo', render: (p) => p.number },
  { key: 'date', header: 'Fecha', render: (p) => formatBusinessDate(p.paymentDate) },
  { key: 'method', header: 'Método', render: (p) => PAYMENT_METHOD_LABELS[p.method] },
  { key: 'reference', header: 'Referencia', render: (p) => p.reference ?? '—' },
  { key: 'amount', header: 'Monto', render: (p) => formatMoney(p.amount) },
  { key: 'createdBy', header: 'Registrado por', render: (p) => p.createdBy },
]

function ReceivableCard({ receivable: r, listPath }: { receivable: ReceivableDetail; listPath: string }) {
  const { canCollect, canReadPayments } = useReceivablesAccess()
  const { canRead: canReadInvoices } = useInvoicesAccess()
  const [paying, setPaying] = useState(false)
  const [toast, showToast] = useToast()
  const from: FromList = { from: `/receivables/${r.invoiceId}` }
  return (
    <Panel as="article" className={styles.panel}>
      <div className={styles.header}>
        <h2>{r.invoiceNumber} · {r.customerName}</h2>
        <LinkButton to={listPath}>Volver al listado</LinkButton>
      </div>
      <div className={styles.status}><ReceivableStatusBadge paymentStatus={r.paymentStatus} daysOverdue={r.daysOverdue} /></div>
      <Indicators items={[
        { label: 'Total', value: formatMoney(r.total) },
        { label: 'Cobrado', value: formatMoney(r.collected) },
        { label: 'Saldo', value: formatMoney(r.balance) },
      ]} />
      <DetailList items={[
        { label: 'NCF', value: r.ncf },
        { label: 'Fecha de emisión', value: formatBusinessDate(r.issueDate) },
        { label: 'Fecha de vencimiento', value: formatBusinessDate(r.dueDate) },
        { label: 'Días de atraso', value: String(r.daysOverdue) },
        {
          label: 'Factura', value: featureFlags.mockReceivables || !canReadInvoices
            ? <Button variant="link" disabled title={featureFlags.mockReceivables ? MOCK_LINK_HINT : NO_INVOICES_ACCESS}>Ver factura</Button>
            : <LinkButton to={`/invoices/${r.invoiceId}`} state={from}>Ver factura</LinkButton>,
        },
      ]} />
      <div className={styles.section}>
        <h3>Historial de cobros</h3>
        {canReadPayments
          ? <DataTable caption="Historial de cobros" columns={PAYMENT_COLUMNS} rows={r.payments} rowKey={(p) => p.id}
              emptyState={<p>{NO_PAYMENTS}</p>} />
          : <Alert variant="info">{NO_PAYMENTS_ACCESS}</Alert>}
      </div>
      {canCollect && hasBalance(r.balance) && (
        <div className={styles.actions}>
          <Button onClick={() => setPaying(true)}>Registrar cobro</Button>
        </div>
      )}
      <RegisterPaymentModal invoiceId={paying ? r.invoiceId : null} onClose={() => setPaying(false)}
        onRegistered={(n) => showToast(registeredToast(n))}
        onAlreadyPaid={() => showToast(ALREADY_PAID)} />
      {toast}
    </Panel>
  )
}
