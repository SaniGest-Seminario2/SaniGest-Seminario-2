import { useState } from 'react'
import { useLocation, useParams } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { Indicators } from '@/shared/components/Indicators'
import { RecordStatus } from '@/shared/components/RecordStatus'
import { useToast } from '@/shared/components/Toast'
import { featureFlags } from '@/shared/config/env'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { isAnnulled } from '@/features/invoices/model/creditNotes'
import { LedgerStatusBadge } from '@/features/shared-ledger/LedgerStatusBadge'
import { DeleteOpeningBalance } from '@/features/shared-ledger/DeleteOpeningBalance'
import { OPENING_BALANCE } from '@/features/shared-ledger/model/openingBalance'
import { PaymentHistory } from '@/features/shared-ledger/PaymentHistory'
import { toCents } from '@/shared/lib/decimal'
import { formatMoney } from '@/shared/lib/money'
import { listPathFrom, type FromList } from '@/shared/lib/recordNavigation'
import { useGetInvoiceQuery } from '@/features/invoices/api/invoicesApi'
import { useInvoicesAccess } from '@/features/invoices/model/invoicesAccess'
import { isApiError } from '@/shared/api'
import { Actions, Button, DetailList, EmptyState, LinkButton, PageHeader, Panel } from '@/shared/ui'
import { useDeleteOpeningReceivableMutation, useGetReceivableQuery } from './api/receivablesApi'
import { MOCK_LINK_HINT, NO_INVOICES_ACCESS } from './InvoiceLink'
import { hasBalance } from './model/aging'
import { useReceivablesAccess } from './model/receivablesAccess'
import type { ReceivableDetail } from './model/types'
import { registeredToast } from './model/texts'
import { RECEIVABLES_DESCRIPTION, RECEIVABLES_TITLE } from './ReceivablesListPage'
import { ReceivablesGuard } from './ReceivablesGuard'
import { ALREADY_PAID, RegisterPaymentModal } from './RegisterPaymentModal'
import { SendReminder } from './SendReminder'
import { withheldIndicators } from '@/features/shared-ledger/model/withholding'
import styles from '@/features/shared-ledger/Ledger.module.css'

export const NO_PAYMENTS = 'Aún no hay cobros registrados'
export const NO_PAYMENTS_ACCESS = 'No tienes acceso al historial de cobros.'
/** 404 del backend: no existe, es borrador, de contado o de otra empresa. */
export const NOT_A_RECEIVABLE = 'No es una cuenta por cobrar'
export const HAS_COLLECTIONS = 'Ya tiene cobros registrados y no se puede eliminar.'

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

function ReceivableCard({ receivable: r, listPath }: { receivable: ReceivableDetail; listPath: string }) {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { canCollect, canManage, canReadPayments, canRemind } = useReceivablesAccess()
  const { canRead: canReadInvoices } = useInvoicesAccess()
  const [paying, setPaying] = useState(false)
  const [toast, showToast] = useToast()
  const [remove] = useDeleteOpeningReceivableMutation()
  const canCollectIt = canCollect && hasBalance(r.balance)
  const canDelete = canManage && r.openingBalance && !hasBalance(r.collected)
  const canRemindIt = canRemind && hasBalance(r.balance)
  const from: FromList = { from: `/receivables/${r.invoiceId}` }
  return (
    <Panel as="article" className={styles.panel}>
      <div className={styles.header}>
        <h2>{r.invoiceNumber} · {r.customerName}</h2>
        <LinkButton to={listPath}>Volver al listado</LinkButton>
      </div>
      <div className={styles.status}><LedgerStatusBadge paymentStatus={r.paymentStatus} daysOverdue={r.daysOverdue} annulled={isAnnulled(r)} /></div>
      <Indicators items={[
        { label: 'Total', value: formatMoney(r.total) },
        ...(toCents(r.credited) > 0n ? [{ label: 'Acreditado', value: formatMoney(r.credited) }] : []),
        { label: 'Cobrado', value: formatMoney(r.collected) },
        ...withheldIndicators(r),
        { label: 'Saldo', value: formatMoney(r.balance) },
      ]} />
      <DetailList items={[
        ...(r.openingBalance ? [{ label: 'Origen', value: OPENING_BALANCE }] : [{ label: 'NCF', value: r.ncf }]),
        { label: 'Fecha de emisión', value: formatBusinessDate(r.issueDate) },
        { label: 'Fecha de vencimiento', value: formatBusinessDate(r.dueDate) },
        { label: 'Días de atraso', value: String(r.daysOverdue) },
        ...(r.lastReminderOn ? [{ label: 'Último recordatorio', value: formatBusinessDate(r.lastReminderOn) }] : []),
        ...(r.openingBalance ? [] : [{
          label: 'Factura', value: featureFlags.mockReceivables || !canReadInvoices
            ? <Button variant="link" disabled title={featureFlags.mockReceivables ? MOCK_LINK_HINT : NO_INVOICES_ACCESS}>Ver factura</Button>
            : <LinkButton to={`/invoices/${r.invoiceId}`} state={from}>Ver factura</LinkButton>,
        }]),
      ]} />
      <PaymentHistory title="Historial de cobros" numberHeader="Recibo" payments={r.payments} canRead={canReadPayments}
        emptyText={NO_PAYMENTS} noAccessText={NO_PAYMENTS_ACCESS} />
      {(canCollectIt || canDelete || canRemindIt) && (
        <div className={styles.actions}>
          {canDelete && (
            <DeleteOpeningBalance number={r.invoiceNumber} party={r.customerName} conflict={HAS_COLLECTIONS} listPath={listPath}
              onDelete={() => remove({ companyId, invoiceId: r.invoiceId }).unwrap()} />
          )}
          {canRemindIt && (
            <SendReminder receivable={r} companyId={companyId}
              onSent={({ recipientEmail }) => showToast(`Recordatorio enviado a ${recipientEmail}`)} />
          )}
          {canCollectIt && <Button onClick={() => setPaying(true)}>Registrar cobro</Button>}
        </div>
      )}
      <RegisterPaymentModal invoiceId={paying ? r.invoiceId : null} onClose={() => setPaying(false)}
        onRegistered={(n) => showToast(registeredToast(n))}
        onAlreadyPaid={() => showToast(ALREADY_PAID)} />
      {toast}
    </Panel>
  )
}
