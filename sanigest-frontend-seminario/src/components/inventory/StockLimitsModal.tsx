import { useState } from 'react'
import { LOCATION_MAX } from '@/schemas/products'
import { useQuantityDecimals } from '@/hooks/company-settings/useQuantityDecimals'
import { getErrorMessage, isApiError } from '@/errors/apiError'
import { decimalsMessage } from '@/shared/forms/decimalFields'
import { translator } from '@/shared/i18n'
import { compareQuantities, formatQuantity, normalizeQuantity, quantityScale } from '@/shared/lib/quantity'
import { Actions, Alert, Button, Modal, TextField } from '@/components/ui'
import { useUpdateStockLevelMutation } from '@/apis/inventory/inventoryApi'
import type { StockLevel } from '@/types/inventory'
import styles from './Inventory.module.css'

const t = translator('inventory')
const common = translator('common')
const products = translator('products')

type Props = {
  companyId: number
  level: StockLevel
  /** Its name, if there are several. */
  warehouse: string | null
  onClose: () => void
  onSaved: () => void
}

/** Minimum, maximum and location of a product in a warehouse. The units only change with movements. */
export function StockLimitsModal({ companyId, level, warehouse, onClose, onSaved }: Props) {
  const decimals = useQuantityDecimals(companyId)
  const [minStock, setMinStock] = useState(level.minStock ?? '')
  const [maxStock, setMaxStock] = useState(level.maxStock ?? '')
  const [location, setLocation] = useState(level.location ?? '')
  const [checked, setChecked] = useState(false)
  const [save, { isLoading, error }] = useUpdateStockLevelMutation()
  const fromServer = isApiError(error) ? error.fieldErrors : {}

  /** Those already saved may have more decimals than the current settings. */
  function problemOf(text: string, saved: string | null): string | undefined {
    const value = normalizeQuantity(text)
    if (value === null) return products('invalidStock')
    const allowed = Math.max(decimals, quantityScale(saved ?? '0'))
    return quantityScale(value) > allowed ? decimalsMessage(allowed) : undefined
  }
  const min = minStock.trim() || '0'
  const max = maxStock.trim()
  const minProblem = problemOf(min, level.minStock)
  const maxProblem = max === '' ? undefined : problemOf(max, level.maxStock)
    ?? (!minProblem && compareQuantities(normalizeQuantity(max) as string, normalizeQuantity(min) as string) < 0 ? products('maxBelowMin') : undefined)

  async function submit() {
    setChecked(true)
    if (minProblem || maxProblem) return
    const { data } = await save({
      companyId, productId: level.productId, warehouseId: level.warehouseId,
      body: {
        minStock: normalizeQuantity(min) as string, maxStock: max && normalizeQuantity(max) as string, location: location.trim(), version: level.version,
      },
    })
    if (data) onSaved()
  }

  return (
    <Modal open title={t('limitsTitle')} onClose={onClose} busy={isLoading}>
      <form noValidate className={styles.form} onSubmit={(event) => { event.preventDefault(); void submit() }}>
        <p><strong>{level.productName}</strong>{warehouse && ` · ${warehouse}`} · {t('onHandNow', { quantity: formatQuantity(level.onHand) })}</p>
        {error && Object.keys(fromServer).length === 0 && <Alert variant="error">{getErrorMessage(error, { 409: t('limitsChanged') })}</Alert>}
        <TextField label={products('minStock')} inputMode="decimal" autoComplete="off" placeholder="0" hint={t('minimumHint')} value={minStock}
          error={(checked ? minProblem : undefined) ?? fromServer.minStock} onChange={(event) => setMinStock(event.target.value)} />
        <TextField label={products('maxStockOptional')} inputMode="decimal" autoComplete="off" value={maxStock}
          error={(checked ? maxProblem : undefined) ?? fromServer.maxStock} onChange={(event) => setMaxStock(event.target.value)} />
        <TextField label={products('location')} autoComplete="off" maxLength={LOCATION_MAX} placeholder={products('locationExample')} value={location}
          error={fromServer.location} onChange={(event) => setLocation(event.target.value)} />
        <Actions>
          <Button variant="secondary" onClick={onClose} disabled={isLoading}>{common('cancel')}</Button>
          <Button type="submit" loading={isLoading} loadingText={common('saving')}>{t('save')}</Button>
        </Actions>
      </form>
    </Modal>
  )
}
