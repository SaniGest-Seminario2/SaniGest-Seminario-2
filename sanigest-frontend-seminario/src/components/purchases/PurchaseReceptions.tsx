import { useState } from 'react'
import { lotWithDate } from '@/services/inventory/lots'
import { getErrorMessage } from '@/errors/apiError'
import { translator } from '@/shared/i18n'
import { formatQuantity } from '@/shared/lib/quantity'
import { Alert, Button, DataTable, Spinner, type Column } from '@/components/ui'
import { useGetReceptionsQuery } from '@/apis/purchases/purchasesApi'
import { formatBusinessDate } from '@/services/purchases/mappers'
import { usePurchasesAccess } from '@/hooks/access/purchasesAccess'
import { RECEPTION_STATUS_LABELS, type PurchaseDetail, type Reception, type ReceptionProduct } from '@/types/purchases'
import { DRAFT_RECEPTION, COMPLETE_RECEPTION, NO_RECEPTIONS, RECEPTION_TITLE } from '@/constants/purchases'
import { ReceptionModal } from './ReceptionModal'
import styles from './PurchaseReceptions.module.css'

const t = translator('purchases')
const common = translator('common')
const doc = translator('documents')

const PRODUCT_COLUMNS: readonly Column<ReceptionProduct>[] = [
  { key: 'product', header: t('product'), render: (p) => p.productName },
  { key: 'ordered', header: t('ordered'), align: 'end', render: (p) => formatQuantity(p.ordered) },
  { key: 'received', header: t('receivedQuantity'), align: 'end', render: (p) => formatQuantity(p.received) },
  { key: 'pending', header: t('pendingQuantity'), align: 'end', render: (p) => formatQuantity(p.pending) },
]

const RECEPTION_COLUMNS: readonly Column<Reception>[] = [
  { key: 'number', header: t('reception'), render: (r) => r.number },
  { key: 'date', header: doc('date'), render: (r) => formatBusinessDate(r.receptionDate) },
  { key: 'lines', header: t('receivedQuantity'), render: (r) => r.lines.map((l) => `${formatQuantity(l.quantity)} × ${l.productName}${l.lot ? ` · ${lotWithDate(l)}` : ''}${l.serials.length > 0 ? ` (${l.serials.join(', ')})` : ''}`).join(', ') },
  { key: 'notes', header: doc('remarks'), render: (r) => r.notes ?? '—' },
  { key: 'createdBy', header: doc('recordedBy'), render: (r) => r.createdBy },
]

/** What was received and what is pending of a purchase. Each receipt of goods adds stock (the backend's docs/stock-movements.md). */
export function Receptions({ purchase }: { purchase: PurchaseDetail }) {
  if (purchase.status === 'DRAFT') return <p>{DRAFT_RECEPTION}</p>
  return <RegisteredReceptions purchase={purchase} />
}

function RegisteredReceptions({ purchase: p }: { purchase: PurchaseDetail }) {
  const { updatableTypes } = usePurchasesAccess()
  const { data, error, isFetching, refetch } = useGetReceptionsQuery(
    { companyId: p.companyId, purchaseId: p.id }, { refetchOnMountOrArgChange: true })
  const [open, setOpen] = useState(false)
  const [registered, setRegistered] = useState<string | null>(null)
  if (!data) {
    if (isFetching || !error) return <Spinner label={t('loadingReceptions')} />
    return (
      <Alert variant="error">
        <p>{getErrorMessage(error)}</p>
        <Button variant="link" onClick={() => void refetch()}>{common('retry')}</Button>
      </Alert>
    )
  }
  const complete = data.receptionStatus === 'COMPLETE'
  return (
    <div className={styles.section}>
      {registered && <Alert variant="success">{t('receptionRecorded', { number: registered })}</Alert>}
      <p>{complete && data.receptions.length === 0 ? COMPLETE_RECEPTION : t('receptionState', { status: RECEPTION_STATUS_LABELS[data.receptionStatus] })}</p>
      <DataTable caption={t('purchaseProducts')} columns={PRODUCT_COLUMNS} rows={data.products} rowKey={(r) => r.productId} />
      {!(complete && data.receptions.length === 0) && (
        <>
          <h3>{t('deliveries')}</h3>
          <DataTable caption={t('deliveries')} columns={RECEPTION_COLUMNS} rows={data.receptions} rowKey={(r) => r.id}
            emptyState={<p>{NO_RECEPTIONS}</p>} />
        </>
      )}
      {!complete && updatableTypes.includes('PURCHASE') && (
        <div><Button onClick={() => { setRegistered(null); setOpen(true) }}>{RECEPTION_TITLE}</Button></div>
      )}
      <ReceptionModal open={open} companyId={p.companyId} warehouseId={p.warehouseId} data={data} refetch={refetch} onClose={() => setOpen(false)} onRegistered={setRegistered} />
    </div>
  )
}
