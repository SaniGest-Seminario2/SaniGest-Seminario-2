import { useState } from 'react'
import { LOTS_TO_CHOOSE, useGetStockLotsQuery } from '@/apis/inventory/inventoryApi'
import type { StockLevel, StockLot } from '@/types/inventory'
import { LOT_MAX, lotName, lotWithDate } from '@/services/inventory/lots'
import { translator } from '@/shared/i18n'
import { formatQuantity } from '@/shared/lib/quantity'
import { Actions, Button, DataTable, Modal, TextField, type Column } from '@/components/ui'
import { countedProblem, type CountEntry } from '@/services/inventory/stockAdjustments'
import styles from './StockAdjustments.module.css'

const t = translator('products')
const common = translator('common')
const inventory = translator('inventory')

type NewLot = { lot: string; expiresOn: string; text: string }
const EMPTY: NewLot = { lot: '', expiresOn: '', text: '' }

type Props = {
  companyId: number
  warehouseId: string
  product: StockLevel
  /** What was already counted of its lots. */
  entries: readonly CountEntry[]
  quantityDecimals: number
  onClose: () => void
  onCounted: (entries: CountEntry[]) => void
}

/** Physical count of a product controlled by lot: what there is of each lot, and the lots SaniGest did not know. */
export function LotCountModal({ companyId, warehouseId, product, entries, quantityDecimals, onClose, onCounted }: Props) {
  const { currentData, error, isFetching, refetch } = useGetStockLotsQuery(
    { companyId, warehouseId, productId: product.productId, size: LOTS_TO_CHOOSE }, { refetchOnMountOrArgChange: true })
  const lots = currentData?.items ?? []
  const [texts, setTexts] = useState<Readonly<Record<string, string>>>(
    () => Object.fromEntries(entries.filter((entry) => !entry.isNewLot).map((entry) => [entry.lot ?? '', entry.text])))
  const [added, setAdded] = useState<readonly NewLot[]>(
    () => entries.filter((entry) => entry.isNewLot).map((entry) => ({ lot: entry.lot ?? '', expiresOn: entry.expiresOn ?? '', text: entry.text })))
  const [checked, setChecked] = useState(false)

  const entryOf = (lot: string | null, text: string, expected: string): CountEntry => ({
    key: `${product.productId}:${lot ?? ''}`, productId: product.productId, sku: product.sku, name: product.productName, lot, expected, text,
  })
  const typedText = (stockLot: StockLot) => texts[stockLot.lot ?? ''] ?? ''
  function problemOf(stockLot: StockLot) {
    if (typedText(stockLot).trim() === '') return null
    return countedProblem(typedText(stockLot), stockLot.onHand, 'COUNT', quantityDecimals)
  }
  const isBlank = (row: NewLot) => row.lot.trim() === '' && row.text.trim() === '' && row.expiresOn === ''
  function lotProblem(row: NewLot, index: number) {
    const lot = row.lot.trim()
    if (isBlank(row)) return undefined
    if (lot === '') return t('lotRequired')
    return lots.some((knownLot) => knownLot.lot === lot) || added.some((other, position) => position < index && other.lot.trim() === lot) ? t('lotRepeated') : undefined
  }
  const quantityProblem = (row: NewLot) => (isBlank(row) ? undefined : countedProblem(row.text, '0', 'COUNT', quantityDecimals) ?? undefined)
  const changeAddedLot = (index: number, changes: Partial<NewLot>) => setAdded((all) => all.map((row, position) => (position === index ? { ...row, ...changes } : row)))

  function save() {
    setChecked(true)
    if (lots.some((lot) => problemOf(lot) !== null) || added.some((row, index) => lotProblem(row, index) || quantityProblem(row))) return
    onCounted([
      ...lots.filter((lot) => typedText(lot).trim() !== '').map((lot) => entryOf(lot.lot, typedText(lot), lot.onHand)),
      ...added.filter((row) => !isBlank(row)).map((row) => ({
        ...entryOf(row.lot.trim(), row.text, '0'), isNewLot: true, ...(row.expiresOn && { expiresOn: row.expiresOn }),
      })),
    ])
  }

  const columns: readonly Column<StockLot>[] = [
    { key: 'lot', header: inventory('lots'), render: (lot) => lotWithDate(lot) },
    { key: 'stock', header: t('inSaniGest'), align: 'end', render: (lot) => formatQuantity(lot.onHand) },
    {
      key: 'counted', header: t('counted'), align: 'end',
      render: (lot) => {
        const problem = problemOf(lot)
        return (
          <>
            <input className={styles.counted} inputMode="decimal" autoComplete="off" aria-label={t('countedLot', { lot: lotName(lot.lot) })}
              aria-invalid={problem ? true : undefined} value={typedText(lot)}
              onChange={(event) => setTexts((all) => ({ ...all, [lot.lot ?? '']: event.target.value }))} />
            {problem && <p className={styles.error}>{problem}</p>}
          </>
        )
      },
    },
  ]
  return (
    <Modal open wide title={t('countLotsOf', { name: product.productName })} onClose={onClose}>
      <div className={styles.form}>
        <p>{t('countLotsHint')}</p>
        <DataTable caption={inventory('lots')} columns={columns} rows={currentData?.items} rowKey={(lot) => lot.lot ?? ''} loading={isFetching}
          error={error} onRetry={() => void refetch()} emptyState={<p>{inventory('noLotsOfProduct')}</p>} />
        {currentData && currentData.totalElements > lots.length && <p>{t('manyLots', { max: LOTS_TO_CHOOSE })}</p>}
        {added.map((row, index) => (
          <div key={index} className={styles.newLot} role="group" aria-label={t('addedLot', { number: index + 1 })}>
            <TextField label={t('newLot')} required maxLength={LOT_MAX} autoComplete="off" placeholder={inventory('lotExample')} value={row.lot}
              onChange={(event) => changeAddedLot(index, { lot: event.target.value })} error={checked ? lotProblem(row, index) : undefined} />
            <TextField label={inventory('expiryDate')} type="date" value={row.expiresOn} onChange={(event) => changeAddedLot(index, { expiresOn: event.target.value })} />
            <TextField label={t('countedNewLot')} required inputMode="decimal" autoComplete="off" value={row.text}
              onChange={(event) => changeAddedLot(index, { text: event.target.value })} error={checked ? quantityProblem(row) : undefined} />
          </div>
        ))}
        <div><Button variant="link" onClick={() => setAdded((all) => [...all, EMPTY])}>{t('addLot')}</Button></div>
        <Actions>
          <Button variant="secondary" onClick={onClose}>{common('cancel')}</Button>
          <Button disabled={!currentData || isFetching} onClick={save}>{t('addToCount')}</Button>
        </Actions>
      </div>
    </Modal>
  )
}
