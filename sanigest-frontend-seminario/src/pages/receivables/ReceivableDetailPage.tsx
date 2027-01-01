import { useState } from 'react'
import { useLocation, useParams } from 'react-router'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { Indicators } from '@/components/common/Indicators'
import { RecordStatus } from '@/components/common/RecordStatus'
import { Toast } from '@/components/common/Toast'
import { useToast } from '@/hooks/common/useToast'
import { featureFlags } from '@/shared/config/env'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { isAnnulled } from '@/services/invoices/creditNotes'
import { LedgerStatusBadge } from '@/components/shared-ledger/LedgerStatusBadge'
import { DeleteOpeningBalance } from '@/components/shared-ledger/DeleteOpeningBalance'
import { OPENING_BALANCE } from '@/services/shared-ledger/openingBalance'
import { PaymentHistory } from '@/components/shared-ledger/PaymentHistory'
import { toCents } from '@/shared/lib/decimal'
import { formatMoney } from '@/shared/lib/money'
import { listPathFrom, type FromList } from '@/shared/lib/recordNavigation'
import { useGetInvoiceQuery } from '@/apis/invoices/invoicesApi'
import { useInvoicesAccess } from '@/hooks/access/invoicesAccess'
import { isApiError } from '@/errors/apiError'
import { Actions, BackLink, Button, DetailList, EmptyState, LinkButton, PageHeader, Panel } from '@/components/ui'
import { useDeleteOpeningReceivableMutation, useGetReceivableQuery } from '@/apis/receivables/receivablesApi'
import { registeredToast, MOCK_LINK_HINT, NO_INVOICES_ACCESS, RECEIVABLES_TITLE, ALREADY_PAID, NO_PAYMENTS, NO_PAYMENTS_ACCESS, NOT_A_RECEIVABLE, HAS_COLLECTIONS } from '@/constants/receivables'
import { hasBalance } from '@/services/receivables/aging'
import { useReceivablesAccess } from '@/hooks/access/receivablesAccess'
import type { ReceivableDetail } from '@/types/receivables'
import { ReceivablesGuard } from '@/components/receivables/ReceivablesGuard'
import { RegisterPaymentModal } from '@/components/receivables/RegisterPaymentModal'
import { SendReminder } from '@/components/receivables/SendReminder'
import { withheldIndicators } from '@/services/shared-ledger/withholding'
import styles from '@/components/shared-ledger/Ledger.module.css'
import { translator } from '@/shared/i18n'

const t = translator('receivables')
const common = translator('common')
const doc = translator('documents')

export function ReceivableDetailRoute() {
  const { invoiceId = '' } = useParams()
  return <ReceivablesGuard><ReceivableDetailPage key={invoiceId} invoiceId={invoiceId} /></ReceivablesGuard>
}

function ReceivableDetailPage({ invoiceId }: { invoiceId: string }) {
  const companyId = useActiveCompanyId() as number
  const { state } = useLocation()
  const listPath = listPathFrom(state, '/receivables')
  const { data, error, isFetching, refetch } = useGetReceivableQuery({ companyId, invoiceId }, { refetchOnMountOrArgChange: true })
  return (
    <>
      <PageHeader nested title={RECEIVABLES_TITLE} />
      {data && !error
        ? <ReceivableCard receivable={data} listPath={listPath} />
        : !isFetching && isApiError(error) && error.status === 404
          ? <NotAReceivable invoiceId={invoiceId} listPath={listPath} />
          : <RecordStatus error={isFetching ? undefined : error} listPath={listPath} onRetry={() => void refetch()}
              notFoundText={NOT_A_RECEIVABLE} />}
    </>
  )
}

/** The id may be a cash invoice or a draft: if it exists in invoicing, its record is offered. */
function NotAReceivable({ invoiceId, listPath }: { invoiceId: string; listPath: string }) {
  const companyId = useActiveCompanyId() as number
  const { canRead: canReadInvoices } = useInvoicesAccess()
  const { data: invoice } = useGetInvoiceQuery({ companyId, id: invoiceId }, { skip: !canReadInvoices || featureFlags.mockReceivables })
  return (
    <Panel as="article" className={styles.panel}>
      <EmptyState title={NOT_A_RECEIVABLE} action={
        <Actions>
          {invoice && <LinkButton to={`/invoices/${invoiceId}`}>{t('viewInvoice')}</LinkButton>}
          <LinkButton to={listPath}>{common('backToList')}</LinkButton>
        </Actions>
      } />
    </Panel>
  )
}

function ReceivableCard({ receivable: r, listPath }: { receivable: ReceivableDetail; listPath: string }) {
  const companyId = useActiveCompanyId() as number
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
      <BackLink to={listPath} />
      <div className={styles.header}>
        <h2>{r.invoiceNumber} · {r.customerName}</h2>
      </div>
      <div className={styles.status}><LedgerStatusBadge paymentStatus={r.paymentStatus} daysOverdue={r.daysOverdue} annulled={isAnnulled(r)} /></div>
      <Indicators items={[
        { label: doc('total'), value: formatMoney(r.total) },
        ...(toCents(r.credited) > 0n ? [{ label: doc('credited'), value: formatMoney(r.credited) }] : []),
        { label: doc('collected'), value: formatMoney(r.collected) },
        ...withheldIndicators(r),
        { label: doc('balance'), value: formatMoney(r.balance) },
      ]} />
      <DetailList items={[
        ...(r.openingBalance ? [{ label: doc('origin'), value: OPENING_BALANCE }] : [{ label: 'NCF', value: r.ncf }]),
        { label: doc('issueDate'), value: formatBusinessDate(r.issueDate) },
        { label: doc('dueDate'), value: formatBusinessDate(r.dueDate) },
        { label: doc('daysOverdue'), value: String(r.daysOverdue) },
        ...(r.lastReminderOn ? [{ label: t('lastReminder'), value: formatBusinessDate(r.lastReminderOn) }] : []),
        ...(r.openingBalance ? [] : [{
          label: doc('invoice'), value: featureFlags.mockReceivables || !canReadInvoices
            ? <Button variant="link" disabled title={featureFlags.mockReceivables ? MOCK_LINK_HINT : NO_INVOICES_ACCESS}>{t('viewInvoice')}</Button>
            : <LinkButton to={`/invoices/${r.invoiceId}`} state={from}>{t('viewInvoice')}</LinkButton>,
        }]),
      ]} />
      <PaymentHistory title={t('collectionHistory')} numberHeader={t('receipt')} payments={r.payments} canRead={canReadPayments}
        emptyText={NO_PAYMENTS} noAccessText={NO_PAYMENTS_ACCESS} />
      {(canCollectIt || canDelete || canRemindIt) && (
        <div className={styles.actions}>
          {canDelete && (
            <DeleteOpeningBalance number={r.invoiceNumber} party={r.customerName} conflict={HAS_COLLECTIONS} listPath={listPath}
              onDelete={() => remove({ companyId, invoiceId: r.invoiceId }).unwrap()} />
          )}
          {canRemindIt && (
            <SendReminder receivable={r} companyId={companyId}
              onSent={({ recipientEmail }) => showToast(t('reminderSent', { email: recipientEmail }))} />
          )}
          {canCollectIt && <Button onClick={() => setPaying(true)}>{t('collect')}</Button>}
        </div>
      )}
      <RegisterPaymentModal invoiceId={paying ? r.invoiceId : null} onClose={() => setPaying(false)}
        onRegistered={(n) => showToast(registeredToast(n))}
        onAlreadyPaid={() => showToast(ALREADY_PAID)} />
      <Toast {...toast} />
    </Panel>
  )
}
