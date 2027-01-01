import { useState } from 'react'
import { getErrorMessage, isApiError } from '@/errors/apiError'
import { REQUIRED } from '@/shared/forms/fieldSchemas'
import { translator } from '@/shared/i18n'
import { Actions, Alert, Button, CheckboxField, Modal, TextField } from '@/components/ui'
import { useCreateWarehouseMutation, useUpdateWarehouseMutation } from '@/apis/warehouses/warehousesApi'
import type { Warehouse } from '@/types/warehouses'
import { warehouseName } from '@/hooks/warehouses/useWarehouses'
import styles from './Inventory.module.css'

const t = translator('inventory')
const common = translator('common')

/** Limits of `SaveWarehouseCommand`. */
const CODE_MAX = 20
const NAME_MAX = 100
const ADDRESS_MAX = 250

type Props = {
  companyId: number
  /** Without it, a new one. */
  warehouse?: Warehouse
  onClose: () => void
  onSaved: (warehouse: Warehouse) => void
}

export function WarehouseModal({ companyId, warehouse, onClose, onSaved }: Props) {
  const [code, setCode] = useState(warehouse?.code ?? '')
  const [name, setName] = useState(warehouse ? warehouseName(warehouse) : '')
  const [address, setAddress] = useState(warehouse?.address ?? '')
  const [active, setActive] = useState(warehouse?.active ?? true)
  const [isDefault, setIsDefault] = useState(warehouse?.isDefault ?? false)
  const [checked, setChecked] = useState(false)
  const [create, creation] = useCreateWarehouseMutation()
  const [update, change] = useUpdateWarehouseMutation()
  const { isLoading, error } = warehouse ? change : creation
  const fields = isApiError(error) ? error.fieldErrors : {}
  const validateRequired = (value: string) => (checked && value.trim() === '' ? REQUIRED : undefined)

  async function submit() {
    setChecked(true)
    const body = { code: code.trim(), name: name.trim(), address: address.trim() }
    if (!body.code || !body.name) return
    // The system's name is translated: while it is not changed, it stays without one of its own.
    const ownName = warehouse?.name === null && body.name === warehouseName(warehouse) ? '' : body.name
    const { data } = warehouse
      ? await update({ companyId, id: warehouse.id, body: { ...body, name: ownName, active, isDefault, version: warehouse.version } })
      : await create({ companyId, body })
    if (data) onSaved(data)
  }

  return (
    <Modal open title={warehouse ? t('editWarehouse') : t('newWarehouse')} onClose={onClose} busy={isLoading}>
      <form noValidate className={styles.form} onSubmit={(event) => { event.preventDefault(); void submit() }}>
        {error && Object.keys(fields).length === 0 && <Alert variant="error">{getErrorMessage(error, { 409: t('warehouseChanged') })}</Alert>}
        <TextField label={t('code')} required autoComplete="off" maxLength={CODE_MAX} placeholder={t('codeExample')} value={code}
          error={validateRequired(code) ?? fields.code} onChange={(event) => setCode(event.target.value)} />
        <TextField label={t('name')} required autoComplete="off" maxLength={NAME_MAX} placeholder={t('nameExample')} value={name}
          error={validateRequired(name) ?? fields.name} onChange={(event) => setName(event.target.value)} />
        <TextField label={common('address')} autoComplete="off" maxLength={ADDRESS_MAX} value={address}
          error={fields.address} onChange={(event) => setAddress(event.target.value)} />
        {warehouse && (
          <>
            <CheckboxField label={t('isMain')} hint={warehouse.isDefault ? t('isMainLocked') : t('isMainHint')} disabled={warehouse.isDefault || !active}
              checked={isDefault} error={fields.isDefault} onChange={(event) => setIsDefault(event.target.checked)} />
            <CheckboxField label={t('isActive')} hint={isDefault ? t('activeLocked') : t('activeHint')} disabled={isDefault}
              checked={active} error={fields.active} onChange={(event) => setActive(event.target.checked)} />
          </>
        )}
        <Actions>
          <Button variant="secondary" onClick={onClose} disabled={isLoading}>{common('cancel')}</Button>
          <Button type="submit" loading={isLoading} loadingText={common('saving')}>{t('save')}</Button>
        </Actions>
      </form>
    </Modal>
  )
}
