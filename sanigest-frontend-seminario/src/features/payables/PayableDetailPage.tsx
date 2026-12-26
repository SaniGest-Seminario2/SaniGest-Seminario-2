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
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import { listPathFrom, type FromList } from '@/shared/lib/recordNavigation'
import { Actions, Button, DetailList, EmptyState, LinkButton, PageHeader, Panel } from '@/shared/ui'
import { useDeleteOpeningPayableMutation, useGetPayableQuery } from './api/payablesApi'
import { usePayablesAccess } from './model/payablesAccess'
import { NO_PAYMENTS, registeredToast } from './model/texts'
import type { PayableDetail } from './model/types'
import { PAYABLES_DESCRIPTION, PAYABLES_TITLE } from './PayablesListPage'
import { PayablesGuard } from './PayablesGuard'
import { ViewPurchaseButton } from './PurchaseLink'
import { ALREADY_PAID, PAY_TITLE, RegisterSupplierPaymentModal } from './RegisterSupplierPaymentModal'

/** 404 del backend: no existe, es borrador, de contado o de otra empresa. */
export const NOT_A_PAYABLE = 'No es una cuenta por pagar'
/** 403 del backend: el usuario no puede leer el tipo (p. ej. un gasto sin EXPENSES_READ). */
export const NO_TYPE_ACCESS = 'No tienes acceso a este tipo de registro'
export const HAS_PAYMENTS = 'Ya tiene pagos registrados y no se puede eliminar.'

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
      <PageHeader title={PAYABLES_TITLE} description={PAYABLES_DESCRIPTION} />
      {data && !error
        ? <PayableCard payable={data} listPath={listPath} />
        : !isFetching && isApiError(error) && error.status === 404
          ? <NotAPayable purchaseId={purchaseId} listPath={listPath} />
          : !isFetching && isApiError(error) && error.status === 403
            ? <Panel as="article" className={styles.panel}>
                <EmptyState title={NO_TYPE_ACCESS} action={<LinkButton to={listPath}>Volver al listado</LinkButton>} />
              </Panel>
            : <RecordStatus error={isFetching ? undefined : error} listPath={listPath} onRetry={() => void refetch()}
              notFoundText={NOT_A_PAYABLE} />}
    </>
  )
}

/** El id puede ser una compra de contado o un borrador: si existe en compras, se ofrece su ficha. */
function NotAPayable({ purchaseId, listPath }: { purchaseId: string; listPath: string }) {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { canRead: canReadPurchases } = usePurchasesAccess()
  const { data: purchase } = useGetPurchaseQuery({ companyId, id: purchaseId }, { skip: !canReadPurchases || featureFlags.mockPayables })
  return (
    <Panel as="article" className={styles.panel}>
      <EmptyState title={NOT_A_PAYABLE} action={
        <Actions>
          {purchase && <LinkButton to={`/purchases/${purchaseId}`}>Ver compra</LinkButton>}
          <LinkButton to={listPath}>Volver al listado</LinkButton>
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
      <div className={styles.header}>
        <h2>{p.purchaseNumber} · {p.supplierName}</h2>
        <LinkButton to={listPath}>Volver al listado</LinkButton>
      </div>
      <div className={styles.status}><LedgerStatusBadge paymentStatus={p.paymentStatus} daysOverdue={p.daysOverdue} /></div>
      <Indicators items={[
        { label: 'Total', value: formatMoney(p.total) },
        ...noteIndicators(p),
        { label: 'Pagado', value: formatMoney(p.paid) },
        ...withheldIndicators(p),
        { label: 'Saldo', value: formatMoney(p.balance) },
      ]} />
      <DetailList items={[
        { label: 'Tipo', value: PURCHASE_TYPE_LABELS[p.type] },
        ...(p.openingBalance ? [{ label: 'Origen', value: OPENING_BALANCE }] : [
          { label: 'Factura del proveedor', value: p.supplierInvoiceNumber ?? '—' }, { label: 'NCF', value: p.ncf ?? '—' },
        ]),
        { label: 'Fecha del documento', value: formatBusinessDate(p.documentDate) },
        { label: 'Fecha de vencimiento', value: formatBusinessDate(p.dueDate) },
        { label: 'Días de atraso', value: String(p.daysOverdue) },
        ...(p.openingBalance ? [] : [{ label: 'Compra', value: <ViewPurchaseButton purchaseId={p.purchaseId} type={p.type} state={from} /> }]),
      ]} />
      {/* PAYABLES_READ también cubre el historial: no hay un permiso aparte. */}
      <PaymentHistory title="Historial de pagos" numberHeader="Comprobante" payments={p.payments} canRead emptyText={NO_PAYMENTS} />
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
