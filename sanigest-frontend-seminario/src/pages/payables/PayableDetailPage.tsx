import { useState } from 'react'
import { useLocation, useParams } from 'react-router'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { useGetPurchaseQuery } from '@/apis/purchases/purchasesApi'
import { usePurchasesAccess } from '@/hooks/access/purchasesAccess'
import { noteIndicators } from '@/services/purchases/supplierNotes'
import { PURCHASE_TYPE_LABELS } from '@/types/purchases'
import { LedgerStatusBadge } from '@/components/shared-ledger/LedgerStatusBadge'
import { hasBalance } from '@/services/shared-ledger/aging'
import { DeleteOpeningBalance } from '@/components/shared-ledger/DeleteOpeningBalance'
import { OPENING_BALANCE } from '@/services/shared-ledger/openingBalance'
import { PaymentHistory } from '@/components/shared-ledger/PaymentHistory'
import { withheldIndicators } from '@/services/shared-ledger/withholding'
import styles from '@/components/shared-ledger/Ledger.module.css'
import { isApiError } from '@/errors/apiError'
import { Indicators } from '@/components/common/Indicators'
import { RecordStatus } from '@/components/common/RecordStatus'
import { Toast } from '@/components/common/Toast'
import { useToast } from '@/hooks/common/useToast'
import { featureFlags } from '@/shared/config/env'
import { translator } from '@/shared/i18n'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import { listPathFrom, type FromList } from '@/shared/lib/recordNavigation'
import { Actions, BackLink, Button, DetailList, EmptyState, LinkButton, PageHeader, Panel } from '@/components/ui'
import { useDeleteOpeningPayableMutation, useGetPayableQuery } from '@/apis/payables/payablesApi'
import { usePayablesAccess } from '@/hooks/access/payablesAccess'
import { NO_PAYMENTS, registeredToast, PAYABLES_TITLE, ALREADY_PAID, PAY_TITLE, NOT_A_PAYABLE, NO_TYPE_ACCESS, HAS_PAYMENTS } from '@/constants/payables'
import type { PayableDetail } from '@/types/payables'
import { PayablesGuard } from '@/components/payables/PayablesGuard'
import { ViewPurchaseButton } from '@/components/payables/PurchaseLink'
import { RegisterSupplierPaymentModal } from '@/components/payables/RegisterSupplierPaymentModal'

const t = translator('payables')
const common = translator('common')
const doc = translator('documents')

export function PayableDetailRoute() {
  const { purchaseId = '' } = useParams()
  return <PayablesGuard><PayableDetailPage key={purchaseId} purchaseId={purchaseId} /></PayablesGuard>
}

function PayableDetailPage({ purchaseId }: { purchaseId: string }) {
  const companyId = useActiveCompanyId() as number
  const { state } = useLocation()
  const listPath = listPathFrom(state, '/payables')
  const { data, error, isFetching, refetch } = useGetPayableQuery({ companyId, purchaseId }, { refetchOnMountOrArgChange: true })
  return (
    <>
      <PageHeader nested title={PAYABLES_TITLE} />
      {data && !error
        ? <PayableCard payable={data} listPath={listPath} />
        : !isFetching && isApiError(error) && error.status === 404
          ? <NotAPayable purchaseId={purchaseId} listPath={listPath} />
          : !isFetching && isApiError(error) && error.status === 403
            ? <Panel as="article" className={styles.panel}>
                <EmptyState title={NO_TYPE_ACCESS} action={<LinkButton to={listPath}>{common('backToList')}</LinkButton>} />
              </Panel>
            : <RecordStatus error={isFetching ? undefined : error} listPath={listPath} onRetry={() => void refetch()}
              notFoundText={NOT_A_PAYABLE} />}
    </>
  )
}

/** The id may be a cash purchase or a draft: if it exists in purchases, its record is offered. */
function NotAPayable({ purchaseId, listPath }: { purchaseId: string; listPath: string }) {
  const companyId = useActiveCompanyId() as number
  const { canRead: canReadPurchases } = usePurchasesAccess()
  const { data: purchase } = useGetPurchaseQuery({ companyId, id: purchaseId }, { skip: !canReadPurchases || featureFlags.mockPayables })
  return (
    <Panel as="article" className={styles.panel}>
      <EmptyState title={NOT_A_PAYABLE} action={
        <Actions>
          {purchase && <LinkButton to={`/purchases/${purchaseId}`}>{t('viewPurchase')}</LinkButton>}
          <LinkButton to={listPath}>{common('backToList')}</LinkButton>
        </Actions>
      } />
    </Panel>
  )
}

function PayableCard({ payable, listPath }: { payable: PayableDetail; listPath: string }) {
  const companyId = useActiveCompanyId() as number
  const { canPay } = usePayablesAccess()
  const [paying, setPaying] = useState(false)
  const [toast, showToast] = useToast()
  const [remove] = useDeleteOpeningPayableMutation()
  const canDelete = payable.openingBalance && !hasBalance(payable.paid)
  const from: FromList = { from: `/payables/${payable.purchaseId}` }
  return (
    <Panel as="article" className={styles.panel}>
      <BackLink to={listPath} />
      <div className={styles.header}>
        <h2>{payable.purchaseNumber} · {payable.supplierName}</h2>
      </div>
      <div className={styles.status}><LedgerStatusBadge paymentStatus={payable.paymentStatus} daysOverdue={payable.daysOverdue} /></div>
      <Indicators items={[
        { label: doc('total'), value: formatMoney(payable.total) },
        ...noteIndicators(payable),
        { label: doc('paid'), value: formatMoney(payable.paid) },
        ...withheldIndicators(payable),
        { label: doc('balance'), value: formatMoney(payable.balance) },
      ]} />
      <DetailList items={[
        { label: common('type'), value: PURCHASE_TYPE_LABELS[payable.type] },
        ...(payable.openingBalance ? [{ label: doc('origin'), value: OPENING_BALANCE }] : [
          { label: doc('supplierInvoice'), value: payable.supplierInvoiceNumber ?? '—' }, { label: 'NCF', value: payable.ncf ?? '—' },
        ]),
        { label: doc('documentDate'), value: formatBusinessDate(payable.documentDate) },
        { label: doc('dueDate'), value: formatBusinessDate(payable.dueDate) },
        { label: doc('daysOverdue'), value: String(payable.daysOverdue) },
        ...(payable.openingBalance ? [] : [{ label: t('purchase'), value: <ViewPurchaseButton purchaseId={payable.purchaseId} type={payable.type} state={from} /> }]),
      ]} />
      {/* PAYABLES_READ also covers the history: there is no separate permission. */}
      <PaymentHistory title={doc('paymentHistory')} numberHeader={doc('paymentNumber')} payments={payable.payments} canRead emptyText={NO_PAYMENTS} />
      {canPay && (hasBalance(payable.balance) || canDelete) && (
        <div className={styles.actions}>
          {canDelete && (
            <DeleteOpeningBalance number={payable.purchaseNumber} party={payable.supplierName} conflict={HAS_PAYMENTS} listPath={listPath}
              onDelete={() => remove({ companyId, purchaseId: payable.purchaseId }).unwrap()} />
          )}
          {hasBalance(payable.balance) && <Button onClick={() => setPaying(true)}>{PAY_TITLE}</Button>}
        </div>
      )}
      <RegisterSupplierPaymentModal purchaseId={paying ? payable.purchaseId : null} onClose={() => setPaying(false)}
        onRegistered={(count) => showToast(registeredToast(count))}
        onAlreadyPaid={() => showToast(ALREADY_PAID)} />
      <Toast {...toast} />
    </Panel>
  )
}
