import { useState } from 'react'
import { useGetSerialsToCountQuery } from '@/apis/inventory/inventoryApi'
import { useWarehouses } from '@/hooks/warehouses/useWarehouses'
import { SerialsField } from './SerialsField'
import { WarehouseField } from '@/components/warehouses/WarehouseField'
import { getErrorMessage, isApiError, isUncertainWrite } from '@/errors/apiError'
import { StrongText } from '@/components/common/StrongText'
import { useIdempotencyKey } from '@/hooks/common/useIdempotencyKey'
import { useSingleSubmit } from '@/hooks/common/useSingleSubmit'
import { translator } from '@/shared/i18n'
import { Actions, Alert, Button, SelectField, TextAreaField } from '@/components/ui'
import { useAdjustStockMutation } from '@/apis/inventory/stockApi'
import {
  ADJUSTMENT_MAX_LINES, ADJUSTMENT_NOTES_MAX, ADJUSTMENT_REASON_LABELS, ADJUSTMENT_REASONS, needsDifference, NOTES_REQUIRED, serialLine,
  type AdjustmentReason, type AdjustStockRequest,
} from '@/services/inventory/stockAdjustments'
import type { ProductDetail } from '@/types/products'
import styles from './StockAdjustments.module.css'

const t = translator('products')
const common = translator('common')
const doc = translator('documents')
const inventory = translator('inventory')

// A serial number has no expiry date.
const REASON_OPTIONS = [
  { value: '', label: t('selectReason') },
  ...ADJUSTMENT_REASONS.filter((value) => value !== 'EXPIRED').map((value) => ({ value, label: ADJUSTMENT_REASON_LABELS[value] })),
]
/** What is damaged or lost only leaves. */
const canEnter = (reason: AdjustmentReason | '') => reason === 'COUNT' || reason === 'CORRECTION'

type Props = { product: ProductDetail; onClose: () => void; onAdjusted: (number: string) => void; onBusy: (busy: boolean) => void }

/** Corrects the stock of a product with serial numbers: which ones are no longer there and which ones turned up. */
export function AdjustSerialsForm({ product, onClose, onAdjusted, onBusy }: Props) {
  const { companyId, id } = product
  const { several, defaultId } = useWarehouses(companyId)
  const [chosen, setChosen] = useState('')
  const warehouseId = several ? chosen || defaultId : ''
  const { currentData, error, isFetching, refetch } = useGetSerialsToCountQuery({ companyId, productId: id, warehouseId }, { refetchOnMountOrArgChange: true })
  const [reason, setReason] = useState<AdjustmentReason | ''>('')
  const [gone, setGone] = useState<string[]>([])
  const [found, setFound] = useState<string[]>([])
  const [notes, setNotes] = useState('')
  const [checked, setChecked] = useState(false)
  const [notice, setNotice] = useState<string | null>(null)
  const [adjust] = useAdjustStockMutation()
  const idempotency = useIdempotencyKey()

  const entering = canEnter(reason) ? found : []
  const changes = gone.length + entering.length
  const serialsError = changes === 0 ? t('chooseSerials') : changes > ADJUSTMENT_MAX_LINES ? t('serialsTooMany', { max: ADJUSTMENT_MAX_LINES }) : undefined
  const notesError = reason !== '' && needsDifference(reason) && notes.trim() === '' ? NOTES_REQUIRED : undefined

  async function sendAdjustment(body: AdjustStockRequest) {
    onBusy(true)
    setNotice(null)
    try {
      const { data, error: failure } = await adjust({ companyId, body, idempotencyKey: idempotency.keyFor(body) })
      if (data) {
        onAdjusted(data.number)
        onClose()
        return
      }
      idempotency.rejected()
      if (isUncertainWrite(failure)) return setNotice(t('adjustUncertain'))
      const fields = Object.entries(isApiError(failure) ? failure.fieldErrors : {}).map(([field, message]) => {
        const line = /^lines\.(\d+)\./.exec(field)
        return line ? `${body.lines[Number(line[1])].lot}: ${message}` : message
      })
      setNotice(fields.join('. ') || getErrorMessage(failure))
      void refetch()
    } finally {
      onBusy(false)
    }
  }
  const [submit, saving] = useSingleSubmit(sendAdjustment)

  function save() {
    setChecked(true)
    if (reason === '' || serialsError || notesError) return
    void submit({
      reason, notes: notes.trim() || null, ...(warehouseId && { warehouseId }),
      lines: [...gone.map((serial) => serialLine(id, serial, false)), ...entering.map((serial) => serialLine(id, serial, true))],
    })
  }

  return (
    <form noValidate className={styles.form} onSubmit={(event) => { event.preventDefault(); save() }}>
      <WarehouseField companyId={companyId} value={warehouseId} disabled={saving} onChange={(warehouse) => { setChosen(warehouse); setGone([]) }} />
      {!currentData && (error && !isFetching
        ? <Alert variant="error"><p>{getErrorMessage(error)}</p><Button variant="link" onClick={() => void refetch()}>{common('retry')}</Button></Alert>
        : <p role="status">{inventory('loadingStock')}</p>)}
      {currentData && <p><StrongText>{t('serialsNow', { count: currentData.length, name: product.name })}</StrongText></p>}
      {notice && <Alert variant="error">{notice}</Alert>}
      <SelectField label={doc('reason')} required options={REASON_OPTIONS} value={reason} disabled={saving}
        error={checked && reason === '' ? t('selectReason') : undefined} onChange={(event) => setReason(event.target.value as AdjustmentReason | '')} />
      <SerialsField label={t('serialsGone')} hint={t('serialsGoneHint')} value={gone} onChange={setGone} options={currentData ?? []} disabled={saving || !currentData}
        error={checked ? serialsError : undefined} />
      {canEnter(reason) && (
        <SerialsField label={t('serialsFound')} hint={t('serialsFoundHint')} value={found} onChange={setFound} disabled={saving} />
      )}
      <TextAreaField label={t('explanation')} rows={3} maxLength={ADJUSTMENT_NOTES_MAX} required={reason !== '' && needsDifference(reason)}
        placeholder={t('explanationExample')} value={notes} disabled={saving} error={checked ? notesError : undefined} onChange={(event) => setNotes(event.target.value)} />
      <Actions>
        <Button variant="secondary" onClick={onClose} disabled={saving}>{common('cancel')}</Button>
        <Button type="submit" disabled={!currentData} loading={saving} loadingText={common('saving')}>{t('saveAdjustment')}</Button>
      </Actions>
    </form>
  )
}
