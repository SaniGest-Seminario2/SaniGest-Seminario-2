import { useState } from 'react'
import { lotWithDate } from '@/services/inventory/lots'
import { getErrorMessage } from '@/errors/apiError'
import { translator } from '@/shared/i18n'
import { formatQuantity } from '@/shared/lib/quantity'
import { Alert, Button, DataTable, Spinner, type Column } from '@/components/ui'
import { useGetReceptionsQuery } from '@/apis/purchases/purchasesApi'
import { formatBusinessDate } from '@/services/purchases/purchaseMappers'
import { usePurchasesAccess } from '@/hooks/access/purchasesAccess'
import { RECEPTION_STATUS_LABELS, type PurchaseDetail, type Reception, type ReceptionProduct } from '@/types/purchases'
import { DRAFT_RECEPTION, COMPLETE_RECEPTION, NO_RECEPTIONS, RECEPTION_TITLE } from '@/constants/purchases'
import { ReceptionModal } from './ReceptionModal'
import styles from './PurchaseReceptions.module.css'

const t = translator('purchases')
const common = translator('common')
const doc = translator('documents')

const PRODUCT_COLUMNS: readonly Column<ReceptionProduct>[] = [
  { key: 'product', header: t('product'), render: (product) => product.productName },
  { key: 'ordered', header: t('ordered'), align: 'end', render: (product) => formatQuantity(product.ordered) },
  { key: 'received', header: t('receivedQuantity'), align: 'end', render: (product) => formatQuantity(product.received) },
  { key: 'pending', header: t('pendingQuantity'), align: 'end', render: (product) => formatQuantity(product.pending) },
]

const RECEPTION_COLUMNS: readonly Column<Reception>[] = [
  { key: 'number', header: t('reception'), render: (reception) => reception.number },
  { key: 'date', header: doc('date'), render: (reception) => formatBusinessDate(reception.receptionDate) },
  { key: 'lines', header: t('receivedQuantity'), render: (reception) => reception.lines.map((line) => `${formatQuantity(line.quantity)} × ${line.productName}${line.lot ? ` · ${lotWithDate(line)}` : ''}${line.serials.length > 0 ? ` (${line.serials.join(', ')})` : ''}`).join(', ') },
  { key: 'notes', header: doc('remarks'), render: (reception) => reception.notes ?? '—' },
  { key: 'createdBy', header: doc('recordedBy'), render: (reception) => reception.createdBy },
]

/** What was received and what is pending of a purchase. Each receipt of goods adds stock (the backend's docs/stock-movements.md). */
export function ReceptionList({ purchase }: { purchase: PurchaseDetail }) {
  if (purchase.status === 'DRAFT') return <p>{DRAFT_RECEPTION}</p>
  return <RegisteredReceptions purchase={purchase} />
}

function RegisteredReceptions({ purchase }: { purchase: PurchaseDetail }) {
  const { updatableTypes } = usePurchasesAccess()
  const { data, error, isFetching, refetch } = useGetReceptionsQuery(
    { companyId: purchase.companyId, purchaseId: purchase.id }, { refetchOnMountOrArgChange: true })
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
      <DataTable caption={t('purchaseProducts')} columns={PRODUCT_COLUMNS} rows={data.products} rowKey={(product) => product.productId} />
      {!(complete && data.receptions.length === 0) && (
        <>
          <h3>{t('deliveries')}</h3>
          <DataTable caption={t('deliveries')} columns={RECEPTION_COLUMNS} rows={data.receptions} rowKey={(reception) => reception.id}
            emptyState={<p>{NO_RECEPTIONS}</p>} />
        </>
      )}
      {!complete && updatableTypes.includes('PURCHASE') && (
        <div><Button onClick={() => { setRegistered(null); setOpen(true) }}>{RECEPTION_TITLE}</Button></div>
      )}
      <ReceptionModal open={open} companyId={purchase.companyId} warehouseId={purchase.warehouseId} data={data} refetch={refetch} onClose={() => setOpen(false)} onRegistered={setRegistered} />
    </div>
  )
}
