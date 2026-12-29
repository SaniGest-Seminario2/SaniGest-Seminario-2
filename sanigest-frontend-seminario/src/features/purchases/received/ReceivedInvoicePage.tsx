import { useState } from 'react'
import { Link, useLocation, useParams } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { usePermission } from '@/features/company/usePermission'
import { POLL_MS } from '@/features/invoices/model/types'
import { usedTaxes } from '@/features/shared-ledger/model/addedTaxes'
import { useSuppliersAccess } from '@/features/suppliers/model/suppliersAccess'
import { getErrorMessage } from '@/shared/api'
import { RecordStatus } from '@/shared/components/RecordStatus'
import { translator } from '@/shared/i18n'
import { formatBusinessDate, trimPercent } from '@/shared/lib/businessDate'
import { formatTaxId } from '@/shared/lib/dominicanTaxId'
import { formatDateTime } from '@/shared/lib/formatDate'
import { formatMoney } from '@/shared/lib/money'
import { formatQuantity } from '@/shared/lib/quantity'
import { listPathFrom } from '@/shared/lib/recordNavigation'
import {
  Actions, Alert, BackLink, Button, ConfirmDialog, DataTable, DetailList, LinkButton, Modal, PageHeader, Panel, TextAreaField, type Column,
} from '@/shared/ui'
import { usePurchasesAccess } from '../model/purchasesAccess'
import { PAYMENT_CONDITION_LABELS } from '../model/types'
import styles from '../PurchaseDetailPage.module.css'
import { useGetReceivedInvoiceQuery, useRespondReceivedInvoiceMutation } from './receivedInvoicesApi'
import { ReceivedGuard } from './ReceivedGuard'
import { ReceivedStatusBadge } from './ReceivedStatusBadge'
import { REASON_MAX, receivedPath, type ReceivedInvoice, type ReceivedLine, type ReceivedResponse } from './types'

const t = translator('purchases')
const common = translator('common')
const doc = translator('documents')

const LIST = '/purchases/received'
const ANSWERED = t('answered')

export function ReceivedInvoiceRoute() {
  const { receivedId = '' } = useParams()
  return <ReceivedGuard><ReceivedInvoicePage key={receivedId} id={receivedId} /></ReceivedGuard>
}

function ReceivedInvoicePage({ id }: { id: string }) {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const listPath = listPathFrom(useLocation().state, LIST)
  const { currentData } = useGetReceivedInvoiceQuery({ companyId, id })
  // La respuesta se envía en segundo plano.
  const waiting = currentData !== undefined && currentData.status !== 'PENDING' && !currentData.responseSent
  const { data, error, isFetching, refetch } = useGetReceivedInvoiceQuery({ companyId, id },
    { refetchOnMountOrArgChange: true, pollingInterval: waiting ? POLL_MS : 0 })
  return (
    <>
      <PageHeader nested title={t('receivedInvoice')} />
      {data && !error
        ? <ReceivedCard companyId={companyId} invoice={data} listPath={listPath} />
        : <RecordStatus error={isFetching ? undefined : error} listPath={listPath} onRetry={() => void refetch()}
            notFoundText={t('invoiceNotFound')} />}
    </>
  )
}

const COLUMNS: readonly Column<ReceivedLine>[] = [
  { key: 'description', header: common('description'), render: (l) => l.description },
  { key: 'quantity', header: doc('quantity'), align: 'end', render: (l) => formatQuantity(l.quantity) },
  { key: 'price', header: t('price'), align: 'end', render: (l) => formatMoney(l.unitPrice) },
  { key: 'discount', header: doc('discount'), align: 'end', render: (l) => `${trimPercent(l.discountPercent)}%` },
  { key: 'itbis', header: 'ITBIS', align: 'end', render: (l) => `${trimPercent(l.itbisRate)}%` },
  { key: 'total', header: doc('total'), align: 'end', render: (l) => formatMoney(l.total) },
]

function ReceivedCard({ companyId, invoice: r, listPath }: { companyId: number; invoice: ReceivedInvoice; listPath: string }) {
  const canRespond = usePermission('PURCHASES_CREATE')
  const { canCreate } = usePurchasesAccess()
  const { canCreate: canCreateSupplier } = useSuppliersAccess()
  const [answering, setAnswering] = useState<ReceivedResponse['decision'] | null>(null)
  const canRegister = r.status !== 'REJECTED' && r.purchase === null
  return (
    <Panel as="article" className={styles.panel}>
      <BackLink to={listPath} />
      <div className={styles.header}>
        <h2>{r.ncf} · {r.issuerName}</h2>
      </div>
      <div className={styles.status}>
        <ReceivedStatusBadge status={r.status} />
        {r.status === 'PENDING'
          ? <span>{t('tellSupplier')}</span>
          : <span>{r.responseSent ? t('responseSent') : t('sendingResponse')}</span>}
      </div>
      {canRegister && r.supplierId === null && (
        <Alert variant="info">
          <p style={{ marginBottom: 12 }}>{t('unknownIssuer', { name: r.issuerName })}</p>
          {canCreateSupplier && (
            <LinkButton to="/suppliers/new" state={{ supplier: { name: r.issuerName, taxId: r.issuerTaxId }, returnTo: receivedPath(r.id) }}>
              {t('addSupplier')}
            </LinkButton>
          )}
        </Alert>
      )}
      <DetailList items={[
        { label: doc('supplier'), value: r.issuerName },
        { label: t('taxId'), value: formatTaxId(r.issuerTaxId) },
        { label: 'e-NCF', value: r.ncf },
        { label: t('invoiceDate'), value: formatBusinessDate(r.issueDate) },
        { label: doc('paymentCondition'), value: PAYMENT_CONDITION_LABELS[r.paymentCondition] },
        ...(r.dueDate ? [{ label: doc('due'), value: formatBusinessDate(r.dueDate) }] : []),
        { label: t('receivedOn'), value: formatDateTime(r.receivedAt) },
        ...(r.respondedAt ? [{ label: t('respondedOn'), value: `${r.respondedBy} · ${formatDateTime(r.respondedAt)}` }] : []),
        ...(r.reason ? [{ label: t('rejectionReason'), value: r.reason }] : []),
        { label: t('purchase'), value: r.purchase ? <Link to={`/purchases/${r.purchase.id}`}>{r.purchase.number}</Link> : t('notRecorded') },
      ]} />
      <div className={styles.lines}>
        <DataTable caption={doc('lineItems')} columns={COLUMNS} rows={r.lines} rowKey={(l) => String(r.lines.indexOf(l))} />
      </div>
      <dl className={styles.totals} aria-label={doc('totals')}>
        <div><dt>{doc('subtotal')}</dt><dd>{formatMoney(r.subtotal)}</dd></div>
        <div><dt>{doc('discounts')}</dt><dd>{formatMoney(r.discount)}</dd></div>
        <div><dt>ITBIS</dt><dd>{formatMoney(r.itbis)}</dd></div>
        {usedTaxes(r.taxes).map(({ name, label }) => <div key={name}><dt>{label}</dt><dd>{formatMoney(r.taxes[name])}</dd></div>)}
        <div className={styles.total}><dt>{doc('total')}</dt><dd>{formatMoney(r.total)}</dd></div>
      </dl>
      <div className={styles.actions}>
        {r.status === 'PENDING' && canRespond && (
          <>
            {r.purchase === null && <Button variant="secondary" onClick={() => setAnswering('REJECTED')}>{t('reject')}</Button>}
            <Button variant="secondary" onClick={() => setAnswering('APPROVED')}>{t('approve')}</Button>
          </>
        )}
        {canRegister && r.supplierId !== null && canCreate && (
          <LinkButton variant="primary" to={`/purchases/new?received=${r.id}`}>{t('recordPurchase')}</LinkButton>
        )}
      </div>
      {answering && <ResponseDialog companyId={companyId} invoice={r} decision={answering} onClose={() => setAnswering(null)} />}
    </Panel>
  )
}

type ResponseProps = { companyId: number; invoice: ReceivedInvoice; decision: ReceivedResponse['decision']; onClose: () => void }

function ResponseDialog({ companyId, invoice, decision, onClose }: ResponseProps) {
  const [respond, { isLoading, error }] = useRespondReceivedInvoiceMutation()
  const [reason, setReason] = useState('')
  const message = error ? getErrorMessage(error, { 409: ANSWERED }) : null
  const send = async (body: ReceivedResponse) => {
    const { data } = await respond({ companyId, id: invoice.id, body })
    if (data) onClose()
  }
  if (decision === 'APPROVED') {
    return (
      <ConfirmDialog open title={t('confirmApprove')} confirmLabel={t('approve')} loading={isLoading} error={message}
        description={<p>{t('responseWarning', { name: invoice.issuerName })}</p>}
        onConfirm={() => void send({ decision })} onCancel={onClose} />
    )
  }
  return (
    <Modal open title={t('rejectInvoice')} onClose={onClose} busy={isLoading}>
      <form onSubmit={(event) => { event.preventDefault(); void send({ decision, reason: reason.trim() }) }}>
        {message && <Alert variant="error">{message}</Alert>}
        <p>{t('responseWarning', { name: invoice.issuerName })}</p>
        <TextAreaField label={doc('reason')} required rows={3} maxLength={REASON_MAX} value={reason} placeholder={t('rejectPlaceholder')}
          onChange={(event) => setReason(event.target.value)} />
        <Actions>
          <Button variant="secondary" onClick={onClose} disabled={isLoading}>{common('cancel')}</Button>
          <Button type="submit" variant="danger" loading={isLoading} disabled={reason.trim() === ''}>{t('reject')}</Button>
        </Actions>
      </form>
    </Modal>
  )
}
