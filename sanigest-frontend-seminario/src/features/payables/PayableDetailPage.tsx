import { useState } from 'react'
import { useLocation, useParams } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { useGetPurchaseQuery } from '@/features/purchases/api/purchasesApi'
import { usePurchasesAccess } from '@/features/purchases/model/purchasesAccess'
import { noteIndicators } from '@/features/purchases/model/supplierNotes'
import { PURCHASE_TYPE_LABELS } from '@/features/purchases/model/types'
import { LedgerStatusBadge } from '@/features/shared-ledger/LedgerStatusBadge'
import { hasBalance } from '@/features/shared-ledger/model/aging'
import { DeleteOpeningBalance } from '@/features/shared-ledger/DeleteOpeningBalance'
import { OPENING_BALANCE } from '@/features/shared-ledger/model/openingBalance'
import { PaymentHistory } from '@/features/shared-ledger/PaymentHistory'
import { withheldIndicators } from '@/features/shared-ledger/model/withholding'
import styles from '@/features/shared-ledger/Ledger.module.css'
import { isApiError } from '@/shared/api'
import { Indicators } from '@/shared/components/Indicators'
import { RecordStatus } from '@/shared/components/RecordStatus'
import { useToast } from '@/shared/components/Toast'
import { featureFlags } from '@/shared/config/env'
import { translator } from '@/shared/i18n'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import { listPathFrom, type FromList } from '@/shared/lib/recordNavigation'
import { Actions, BackLink, Button, DetailList, EmptyState, LinkButton, PageHeader, Panel } from '@/shared/ui'
import { useDeleteOpeningPayableMutation, useGetPayableQuery } from './api/payablesApi'
import { usePayablesAccess } from './model/payablesAccess'
import { NO_PAYMENTS, registeredToast, PAYABLES_TITLE, ALREADY_PAID, PAY_TITLE, NOT_A_PAYABLE, NO_TYPE_ACCESS, HAS_PAYMENTS } from './model/texts'
import type { PayableDetail } from './model/types'
import { PayablesGuard } from './PayablesGuard'
import { ViewPurchaseButton } from './PurchaseLink'
import { RegisterSupplierPaymentModal } from './RegisterSupplierPaymentModal'

const t = translator('payables')
const common = translator('common')
const doc = translator('documents')

export function PayableDetailRoute() {
  const { purchaseId = '' } = useParams()
  return <PayablesGuard><PayableDetailPage key={purchaseId} purchaseId={purchaseId} /></PayablesGuard>
}

function PayableDetailPage({ purchaseId }: { purchaseId: string }) {
  const companyId = useAppSelector(selectActiveCompanyId) as number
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
  const companyId = useAppSelector(selectActiveCompanyId) as number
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

function PayableCard({ payable: p, listPath }: { payable: PayableDetail; listPath: string }) {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { canPay } = usePayablesAccess()
  const [paying, setPaying] = useState(false)
  const [toast, showToast] = useToast()
  const [remove] = useDeleteOpeningPayableMutation()
  const canDelete = p.openingBalance && !hasBalance(p.paid)
  const from: FromList = { from: `/payables/${p.purchaseId}` }
  return (
    <Panel as="article" className={styles.panel}>
      <BackLink to={listPath} />
      <div className={styles.header}>
        <h2>{p.purchaseNumber} · {p.supplierName}</h2>
      </div>
      <div className={styles.status}><LedgerStatusBadge paymentStatus={p.paymentStatus} daysOverdue={p.daysOverdue} /></div>
      <Indicators items={[
        { label: doc('total'), value: formatMoney(p.total) },
        ...noteIndicators(p),
        { label: doc('paid'), value: formatMoney(p.paid) },
        ...withheldIndicators(p),
        { label: doc('balance'), value: formatMoney(p.balance) },
      ]} />
      <DetailList items={[
        { label: common('type'), value: PURCHASE_TYPE_LABELS[p.type] },
        ...(p.openingBalance ? [{ label: doc('origin'), value: OPENING_BALANCE }] : [
          { label: doc('supplierInvoice'), value: p.supplierInvoiceNumber ?? '—' }, { label: 'NCF', value: p.ncf ?? '—' },
        ]),
        { label: doc('documentDate'), value: formatBusinessDate(p.documentDate) },
        { label: doc('dueDate'), value: formatBusinessDate(p.dueDate) },
        { label: doc('daysOverdue'), value: String(p.daysOverdue) },
        ...(p.openingBalance ? [] : [{ label: t('purchase'), value: <ViewPurchaseButton purchaseId={p.purchaseId} type={p.type} state={from} /> }]),
      ]} />
      {/* PAYABLES_READ also covers the history: there is no separate permission. */}
      <PaymentHistory title={doc('paymentHistory')} numberHeader={doc('paymentNumber')} payments={p.payments} canRead emptyText={NO_PAYMENTS} />
      {canPay && (hasBalance(p.balance) || canDelete) && (
        <div className={styles.actions}>
          {canDelete && (
            <DeleteOpeningBalance number={p.purchaseNumber} party={p.supplierName} conflict={HAS_PAYMENTS} listPath={listPath}
              onDelete={() => remove({ companyId, purchaseId: p.purchaseId }).unwrap()} />
          )}
          {hasBalance(p.balance) && <Button onClick={() => setPaying(true)}>{PAY_TITLE}</Button>}
        </div>
      )}
      <RegisterSupplierPaymentModal purchaseId={paying ? p.purchaseId : null} onClose={() => setPaying(false)}
        onRegistered={(n) => showToast(registeredToast(n))}
        onAlreadyPaid={() => showToast(ALREADY_PAID)} />
      {toast}
    </Panel>
  )
}
