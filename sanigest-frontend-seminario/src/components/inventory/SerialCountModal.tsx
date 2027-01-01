import { useState } from 'react'
import { useGetSerialsToCountQuery } from '@/apis/inventory/inventoryApi'
import type { StockLevel } from '@/types/inventory'
import { SerialsField } from './SerialsField'
import { getErrorMessage } from '@/errors/apiError'
import { translator } from '@/shared/i18n'
import { Actions, Alert, Button, Modal, Spinner } from '@/components/ui'
import { countSerials, scannedBefore, serialDifferences, type CountEntry } from '@/services/inventory/stockAdjustments'
import styles from './StockAdjustments.module.css'

const t = translator('products')
const common = translator('common')

type Props = {
  companyId: number
  warehouseId: string
  product: StockLevel
  /** What was already counted of its serial numbers. */
  entries: readonly CountEntry[]
  onClose: () => void
  onCounted: (entries: CountEntry[]) => void
}

/** Physical count of a product with serial numbers: the ones that are there are scanned, and SaniGest says which are missing or new. */
export function SerialCountModal({ companyId, warehouseId, product, onClose, ...rest }: Props) {
  const { currentData, error, isFetching, refetch } = useGetSerialsToCountQuery(
    { companyId, warehouseId, productId: product.productId }, { refetchOnMountOrArgChange: true })
  return (
    <Modal open wide title={t('countSerialsOf', { name: product.productName })} onClose={onClose}>
      {currentData && !isFetching
        ? <SerialCountForm known={currentData} product={product} onClose={onClose} {...rest} />
        : error && !isFetching
          ? <Alert variant="error"><p>{getErrorMessage(error)}</p><Button variant="link" onClick={() => void refetch()}>{common('retry')}</Button></Alert>
          : <Spinner />}
    </Modal>
  )
}

function SerialCountForm({ known, product, entries, onClose, onCounted }: Pick<Props, 'product' | 'entries' | 'onClose' | 'onCounted'> & { known: readonly string[] }) {
  const [present, setPresent] = useState<string[]>(() => scannedBefore(known, entries))
  const { missing, added } = serialDifferences(known, present)
  return (
    <div className={styles.form}>
      <p>{t('countSerialsHint')}</p>
      <SerialsField label={t('serialsPresent')} value={present} onChange={setPresent} options={known} partial quantity={String(known.length)} />
      <div role="status" className={styles.form}>
        {missing.length > 0 && <p>{t('serialsMissing', { serials: missing.join(', ') })}</p>}
        {added.length > 0 && <p>{t('serialsNew', { serials: added.join(', ') })}</p>}
      </div>
      <Actions>
        <Button variant="secondary" onClick={onClose}>{common('cancel')}</Button>
        <Button disabled={known.length + present.length === 0} onClick={() => onCounted(countSerials(product, known, present))}>{t('addToCount')}</Button>
      </Actions>
    </div>
  )
}
