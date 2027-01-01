import { translator } from '@/shared/i18n'
import { SelectField } from '@/components/ui'
import { useWarehouses, warehouseName } from '@/hooks/warehouses/useWarehouses'

const t = translator('inventory')

type Props = {
  companyId: number
  /** Empty: the default one, or none with `emptyLabel`. */
  value: string
  onChange: (id: string) => void
  label?: string
  /** One must be chosen: none is proposed. */
  emptyLabel?: string
  /** One that cannot be chosen here, such as the source of a transfer: it is not offered. */
  excludedId?: string
  hint?: string
  error?: string
  disabled?: boolean
  required?: boolean
}

/** Warehouse of a document. With a single one there is nothing to choose, so it is not shown. */
export function WarehouseField({ companyId, value, onChange, label = t('warehouse'), emptyLabel, excludedId, ...rest }: Props) {
  const { warehouses, active, several, defaultId } = useWarehouses(companyId)
  // That of a draft whose warehouse was deactivated later: it has to be seen to be changed.
  const inactive = warehouses.find((warehouse) => warehouse.id === value && !warehouse.active)
  if (!several && !inactive && !rest.error) return null
  const options = [...active, ...(inactive ? [inactive] : [])].filter((warehouse) => warehouse.id !== excludedId).map((warehouse) => ({
    value: warehouse.id, label: warehouse.active ? warehouseName(warehouse) : t('inactiveOption', { name: warehouseName(warehouse) }), disabled: !warehouse.active,
  }))
  return (
    <SelectField label={label} options={emptyLabel === undefined ? options : [{ value: '', label: emptyLabel }, ...options]}
      value={value || (emptyLabel === undefined ? defaultId : '')} onChange={(event) => onChange(event.target.value)} {...rest} />
  )
}
