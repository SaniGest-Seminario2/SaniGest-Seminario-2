import { translator } from '@/shared/i18n'
import { SelectField } from '@/shared/ui'
import { useWarehouses, warehouseName } from './model/useWarehouses'

const t = translator('inventory')

type Props = {
  companyId: number
  /** Empty: the default one. */
  value: string
  onChange: (id: string) => void
  label?: string
  hint?: string
  error?: string
  disabled?: boolean
}

/** Warehouse of a document. With a single one there is nothing to choose, so it is not shown. */
export function WarehouseField({ companyId, value, onChange, label = t('warehouse'), ...rest }: Props) {
  const { warehouses, active, several, defaultId } = useWarehouses(companyId)
  // That of a draft whose warehouse was deactivated later: it has to be seen to be changed.
  const inactive = warehouses.find((w) => w.id === value && !w.active)
  if (!several && !inactive && !rest.error) return null
  const options = [...active, ...(inactive ? [inactive] : [])].map((w) => ({
    value: w.id, label: w.active ? warehouseName(w) : t('inactiveOption', { name: warehouseName(w) }), disabled: !w.active,
  }))
  return <SelectField label={label} options={options} value={value || defaultId} onChange={(event) => onChange(event.target.value)} {...rest} />
}
