import { useState } from 'react'
import { useLocation, useParams } from 'react-router'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { useProductsAccess } from '@/hooks/access/productsAccess'
import { ProductsGuard } from '@/components/products/ProductsGuard'
import counting from '@/components/inventory/StockAdjustments.module.css'
import { RecordLink } from '@/components/common/RecordLink'
import record from '@/components/common/record.module.css'
import { RecordStatus } from '@/components/common/RecordStatus'
import { useSavedNotice } from '@/hooks/common/useSavedNotice'
import { translator } from '@/shared/i18n'
import { formatDateTime } from '@/shared/lib/formatDate'
import { formatQuantity } from '@/shared/lib/quantity'
import { listPathFrom } from '@/shared/lib/recordNavigation'
import { Alert, BackLink, Badge, Button, DataTable, DetailList, LinkButton, PageHeader, Panel, type Column } from '@/components/ui'
import styles from '@/components/inventory/Inventory.module.css'
import { useGetTransferQuery } from '@/apis/inventory/transfersApi'
import type { StockTransfer, StockTransferLine, TransferAction } from '@/types/inventory'
import { pendingOf, TRANSFER_STATUS_LABELS, TRANSFER_STATUS_TONES } from '@/services/inventory/transfers'
import { useWarehouses } from '@/hooks/warehouses/useWarehouses'
import { TransferDialog, type TransferRejection } from '@/components/inventory/TransferDialog'

const t = translator('transfers')
const common = translator('common')
const doc = translator('documents')
const products = translator('products')

const LIST = '/inventory/transfers'

export function TransferDetailRoute() {
  const { transferId = '' } = useParams()
  return <ProductsGuard need="inventory"><TransferDetailPage key={transferId} id={transferId} /></ProductsGuard>
}

function TransferDetailPage({ id }: { id: string }) {
  const companyId = useActiveCompanyId() as number
  const { state } = useLocation()
  const listPath = listPathFrom(state, LIST)
  const saved = useSavedNotice()
  const { data, error, isFetching, refetch } = useGetTransferQuery({ companyId, id }, { refetchOnMountOrArgChange: true })
  return (
    <>
      <PageHeader nested title={t('title')} />
      {data && !error
        ? <TransferCard companyId={companyId} transfer={data} listPath={listPath} saved={saved} />
        : <RecordStatus error={isFetching ? undefined : error} listPath={listPath} onRetry={() => void refetch()} notFoundText={t('notFound')} />}
    </>
  )
}

const quantityColumn: Column<StockTransferLine> =
  { key: 'quantity', header: t('sentQuantity'), align: 'end', render: (line) => formatQuantity(line.quantity) }
const ARRIVED: readonly Column<StockTransferLine>[] = [
  quantityColumn,
  { key: 'received', header: t('received'), align: 'end', render: (line) => formatQuantity(line.received) },
  { key: 'pending', header: t('pending'), align: 'end', render: (line) => formatQuantity(pendingOf(line)) },
]

type CardProps = { companyId: number; transfer: StockTransfer; listPath: string; saved: boolean }

function TransferCard({ companyId, transfer, listPath, saved }: CardProps) {
  const { canAdjustStock } = useProductsAccess()
  const { nameOf } = useWarehouses(companyId)
  /** As it was on opening the dialog: if someone else changes it, the server gives notice. */
  const [dialog, setDialog] = useState<{ action: TransferAction['action']; transfer: StockTransfer } | null>(null)
  const [done, setDone] = useState<TransferAction['action'] | null>(null)
  const [rejection, setRejection] = useState<TransferRejection | null>(null)
  const openAction = (action: TransferAction['action']) => { setDone(null); setRejection(null); setDialog({ action, transfer }) }

  const rejectionNotes = (stockTransferLine: StockTransferLine) => rejection?.lines[stockTransferLine.productId]
  const columns: readonly Column<StockTransferLine>[] = [
    { key: 'sku', header: 'SKU', render: (line) => line.sku },
    {
      key: 'name', header: products('product'),
      render: (line) => <><RecordLink to={`/products/${line.productId}`}>{line.productName}</RecordLink>{line.lot && <p className={counting.lots}>{doc('lotNumber', { lot: line.lot })}</p>}{line.serials.length > 0 && <p className={counting.lots}>{doc('serialNumbers', { serials: line.serials.join(', ') })}</p>}{rejectionNotes(line) && <p className={counting.error}>{rejectionNotes(line)}</p>}</>,
    },
    ...(transfer.sentAt ? ARRIVED : [{ ...quantityColumn, header: doc('quantity') }]),
  ]
  return (
    <Panel as="article" className={`${record.panel} ${styles.record}`}>
      <BackLink to={listPath} />
      <div className={record.header}>
        <div>
          <h2>{transfer.number}</h2>
          <Badge tone={TRANSFER_STATUS_TONES[transfer.status]}>{TRANSFER_STATUS_LABELS[transfer.status]}</Badge>
        </div>
        {canAdjustStock && (
          <div className={record.actions}>
            {transfer.status === 'DRAFT' && (
              <>
                <Button variant="secondary" onClick={() => openAction('cancel')}>{t('cancelTransfer')}</Button>
                <LinkButton to={`${LIST}/${transfer.id}/edit`}>{common('edit')}</LinkButton>
                <Button onClick={() => openAction('send')}>{t('send')}</Button>
              </>
            )}
            {transfer.status === 'IN_TRANSIT' && (
              <>
                <Button variant="secondary" onClick={() => openAction('close')}>{t('close')}</Button>
                <Button onClick={() => openAction('receive')}>{t('receive')}</Button>
              </>
            )}
          </div>
        )}
      </div>
      {done
        ? <Alert variant="success">{t(done === 'receive' && transfer.status === 'IN_TRANSIT' ? 'done_partial' : `done_${done}`)}</Alert>
        : saved && <Alert variant="success">{t('draftSaved')}</Alert>}
      {rejection && <Alert variant="error">{rejection.message}</Alert>}
      <DetailList empty="—" items={[
        { label: t('from'), value: nameOf(transfer.fromWarehouseId) },
        { label: t('to'), value: nameOf(transfer.toWarehouseId) },
        { label: t('createdAt'), value: formatDateTime(transfer.createdAt) },
        ...(transfer.sentAt ? [{ label: t('sentAt'), value: formatDateTime(transfer.sentAt) }] : []),
        ...(transfer.receivedAt ? [{ label: t('receivedAt'), value: formatDateTime(transfer.receivedAt) }] : []),
        ...(transfer.closeReason ? [{ label: t('closeReason'), value: transfer.closeReason }] : []),
        ...(transfer.adjustmentNumber ? [{ label: t('adjustment'), value: transfer.adjustmentNumber }] : []),
        { label: doc('remarks'), value: transfer.notes },
      ]} />
      <DataTable caption={t('products')} columns={columns} rows={transfer.lines} rowKey={(line) => line.productId} />
      {dialog && (
        <TransferDialog companyId={companyId} transfer={dialog.transfer} action={dialog.action}
          fromName={nameOf(transfer.fromWarehouseId) ?? '—'} toName={nameOf(transfer.toWarehouseId) ?? '—'}
          onClose={() => setDialog(null)} onDone={() => { setDialog(null); setDone(dialog.action) }}
          onRejected={(value) => { setDialog(null); setRejection(value) }} />
      )}
    </Panel>
  )
}
