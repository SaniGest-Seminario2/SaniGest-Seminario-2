import { useState } from 'react'
import { Link, useLocation, useParams } from 'react-router'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { usePermission } from '@/hooks/company/usePermission'
import { POLL_MS } from '@/types/invoices'
import { usedTaxes } from '@/services/shared-ledger/addedTaxes'
import { useSuppliersAccess } from '@/hooks/access/suppliersAccess'
import { getErrorMessage } from '@/errors/apiError'
import { RecordStatus } from '@/components/common/RecordStatus'
import { translator } from '@/shared/i18n'
import { formatBusinessDate, trimPercent } from '@/shared/lib/businessDate'
import { formatTaxId } from '@/shared/lib/dominicanTaxId'
import { formatDateTime } from '@/shared/lib/formatDate'
import { formatMoney } from '@/shared/lib/money'
import { formatQuantity } from '@/shared/lib/quantity'
import { listPathFrom } from '@/shared/lib/recordNavigation'
import {
  Actions, Alert, BackLink, Button, ConfirmDialog, DataTable, DetailList, LinkButton, Modal, PageHeader, Panel, TextAreaField, type Column,
} from '@/components/ui'
import { usePurchasesAccess } from '@/hooks/access/purchasesAccess'
import { PAYMENT_CONDITION_LABELS } from '@/types/purchases'
import styles from './PurchaseDetailPage.module.css'
import { useGetReceivedInvoiceQuery, useRespondReceivedInvoiceMutation } from '@/apis/purchases/receivedInvoicesApi'
import { ReceivedGuard } from '@/components/purchases/ReceivedGuard'
import { ReceivedStatusBadge } from '@/components/purchases/ReceivedStatusBadge'
import { REASON_MAX, receivedPath, type ReceivedInvoice, type ReceivedLine, type ReceivedResponse } from '@/types/receivedInvoices'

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
  const companyId = useActiveCompanyId() as number
  const listPath = listPathFrom(useLocation().state, LIST)
  const { currentData } = useGetReceivedInvoiceQuery({ companyId, id })
  // The response is sent in the background.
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
  { key: 'description', header: common('description'), render: (line) => line.description },
  { key: 'quantity', header: doc('quantity'), align: 'end', render: (line) => formatQuantity(line.quantity) },
  { key: 'price', header: t('price'), align: 'end', render: (line) => formatMoney(line.unitPrice) },
  { key: 'discount', header: doc('discount'), align: 'end', render: (line) => `${trimPercent(line.discountPercent)}%` },
  { key: 'itbis', header: 'ITBIS', align: 'end', render: (line) => `${trimPercent(line.itbisRate)}%` },
  { key: 'total', header: doc('total'), align: 'end', render: (line) => formatMoney(line.total) },
]

function ReceivedCard({ companyId, invoice: receivedInvoice, listPath }: { companyId: number; invoice: ReceivedInvoice; listPath: string }) {
  const canRespond = usePermission('PURCHASES_CREATE')
  const { canCreate } = usePurchasesAccess()
  const { canCreate: canCreateSupplier } = useSuppliersAccess()
  const [answering, setAnswering] = useState<ReceivedResponse['decision'] | null>(null)
  const canRegister = receivedInvoice.status !== 'REJECTED' && receivedInvoice.purchase === null
  return (
    <Panel as="article" className={styles.panel}>
      <BackLink to={listPath} />
      <div className={styles.header}>
        <h2>{receivedInvoice.ncf} · {receivedInvoice.issuerName}</h2>
      </div>
      <div className={styles.status}>
        <ReceivedStatusBadge status={receivedInvoice.status} />
        {receivedInvoice.status === 'PENDING'
          ? <span>{t('tellSupplier')}</span>
          : <span>{receivedInvoice.responseSent ? t('responseSent') : t('sendingResponse')}</span>}
      </div>
      {canRegister && receivedInvoice.supplierId === null && (
        <Alert variant="info">
          <p style={{ marginBottom: 12 }}>{t('unknownIssuer', { name: receivedInvoice.issuerName })}</p>
          {canCreateSupplier && (
            <LinkButton to="/suppliers/new" state={{ supplier: { name: receivedInvoice.issuerName, taxId: receivedInvoice.issuerTaxId }, returnTo: receivedPath(receivedInvoice.id) }}>
              {t('addSupplier')}
            </LinkButton>
          )}
        </Alert>
      )}
      <DetailList items={[
        { label: doc('supplier'), value: receivedInvoice.issuerName },
        { label: t('taxId'), value: formatTaxId(receivedInvoice.issuerTaxId) },
        { label: 'e-NCF', value: receivedInvoice.ncf },
        { label: t('invoiceDate'), value: formatBusinessDate(receivedInvoice.issueDate) },
        { label: doc('paymentCondition'), value: PAYMENT_CONDITION_LABELS[receivedInvoice.paymentCondition] },
        ...(receivedInvoice.dueDate ? [{ label: doc('due'), value: formatBusinessDate(receivedInvoice.dueDate) }] : []),
        { label: t('receivedOn'), value: formatDateTime(receivedInvoice.receivedAt) },
        ...(receivedInvoice.respondedAt ? [{ label: t('respondedOn'), value: `${receivedInvoice.respondedBy} · ${formatDateTime(receivedInvoice.respondedAt)}` }] : []),
        ...(receivedInvoice.reason ? [{ label: t('rejectionReason'), value: receivedInvoice.reason }] : []),
        { label: t('purchase'), value: receivedInvoice.purchase ? <Link to={`/purchases/${receivedInvoice.purchase.id}`}>{receivedInvoice.purchase.number}</Link> : t('notRecorded') },
      ]} />
      <div className={styles.lines}>
        <DataTable caption={doc('lineItems')} columns={COLUMNS} rows={receivedInvoice.lines} rowKey={(line) => String(receivedInvoice.lines.indexOf(line))} />
      </div>
      <dl className={styles.totals} aria-label={doc('totals')}>
        <div><dt>{doc('subtotal')}</dt><dd>{formatMoney(receivedInvoice.subtotal)}</dd></div>
        <div><dt>{doc('discounts')}</dt><dd>{formatMoney(receivedInvoice.discount)}</dd></div>
        <div><dt>ITBIS</dt><dd>{formatMoney(receivedInvoice.itbis)}</dd></div>
        {usedTaxes(receivedInvoice.taxes).map(({ name, label }) => <div key={name}><dt>{label}</dt><dd>{formatMoney(receivedInvoice.taxes[name])}</dd></div>)}
        <div className={styles.total}><dt>{doc('total')}</dt><dd>{formatMoney(receivedInvoice.total)}</dd></div>
      </dl>
      <div className={styles.actions}>
        {receivedInvoice.status === 'PENDING' && canRespond && (
          <>
            {receivedInvoice.purchase === null && <Button variant="secondary" onClick={() => setAnswering('REJECTED')}>{t('reject')}</Button>}
            <Button variant="secondary" onClick={() => setAnswering('APPROVED')}>{t('approve')}</Button>
          </>
        )}
        {canRegister && receivedInvoice.supplierId !== null && canCreate && (
          <LinkButton variant="primary" to={`/purchases/new?received=${receivedInvoice.id}`}>{t('recordPurchase')}</LinkButton>
        )}
      </div>
      {answering && <ResponseDialog companyId={companyId} invoice={receivedInvoice} decision={answering} onClose={() => setAnswering(null)} />}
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
