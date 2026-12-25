import { zodResolver } from '@hookform/resolvers/zod'
import type { ReactNode } from 'react'
import { useForm, useWatch, type UseFormSetError } from 'react-hook-form'
import { FormNotice } from '@/shared/components/FormNotice'
import { UnsavedChangesDialog } from '@/shared/components/UnsavedChangesDialog'
import { CREDIT_CONTACT_HINT } from '@/shared/forms/fieldSchemas'
import { useSingleSubmit } from '@/shared/hooks/useSingleSubmit'
import { formatTaxId, isValidTaxId } from '@/shared/lib/dominicanTaxId'
import { Button, Panel, SelectField, TextAreaField, TextField } from '@/shared/ui'
import { NOTES_MAX, supplierSchema, type SupplierFormInput, type SupplierFormOutput } from './model/schemas'
import {
  CREDIT_TERM_DAYS, creditTermLabel, SUPPLIER_CATEGORIES, SUPPLIER_CATEGORY_LABELS, SUPPLIER_PAYMENT_TERM_LABELS,
  SUPPLIER_PAYMENT_TERMS, SUPPLIER_STATUS_LABELS, SUPPLIER_STATUSES, SUPPLY_TYPE_LABELS, SUPPLY_TYPES,
} from './model/types'
import styles from './NewSupplierPage.module.css'

const options = <T extends string>(values: readonly T[], labels: Readonly<Record<T, string>>) =>
  values.map((value) => ({ value, label: labels[value] }))

const CATEGORY_OPTIONS = [{ value: '', label: 'Seleccionar categoría' }, ...options(SUPPLIER_CATEGORIES, SUPPLIER_CATEGORY_LABELS)]
const CREDIT_TERM_OPTIONS = [
  { value: '', label: 'No aplica' },
  ...CREDIT_TERM_DAYS.map((days) => ({ value: String(days), label: creditTermLabel(days) })),
]

const TEXTS = {
  create: { title: 'Nuevo proveedor', intro: 'Registra la información comercial de tu proveedor.', submit: 'Guardar proveedor' },
  edit: { title: 'Editar proveedor', intro: 'Actualiza la información comercial de tu proveedor.', submit: 'Guardar cambios' },
} as const

type SupplierFormProps = {
  mode: 'create' | 'edit'
  defaultValues: SupplierFormInput
  /** Guarda y resuelve sus errores: los de campo con `setError` y los generales en `notice`. */
  onSubmit: (values: SupplierFormOutput, setError: UseFormSetError<SupplierFormInput>) => Promise<void>
  /** Sale del formulario; si hay cambios, `UnsavedChangesDialog` intercepta la navegación y pide confirmación. */
  onCancel: () => void
  notice?: ReactNode
}

/** `#editor-proveedor` de la maqueta: los mismos campos y reglas para el alta y la edición. */
export function SupplierForm({ mode, defaultValues, onSubmit, onCancel, notice }: SupplierFormProps) {
  const texts = TEXTS[mode]
  const {
    control, register, handleSubmit, setError, setValue, clearErrors, trigger, getFieldState,
    formState: { errors, isDirty },
  } = useForm<SupplierFormInput, unknown, SupplierFormOutput>({ resolver: zodResolver(supplierSchema), defaultValues })
  const [submit, saving] = useSingleSubmit((values: SupplierFormOutput) => onSubmit(values, setError))

  const paymentTerm = useWatch({ control, name: 'paymentTerm' })
  const onCredit = paymentTerm !== 'CASH'

  /** El teléfono puede dar error por el correo o la condición de pago: al cambiarlos se revalida si ya lo tenía. */
  function revalidateContact() {
    if (getFieldState('phone').error) void trigger('phone')
  }

  // Regla de proveedores.js: con Contado el plazo se deshabilita y vuelve a "No aplica".
  const paymentTermField = register('paymentTerm', {
    onChange: (event: { target: { value: string } }) => {
      if (event.target.value === 'CASH') {
        setValue('creditTermDays', '', { shouldDirty: true })
        clearErrors('creditTermDays')
      }
      revalidateContact()
    },
  })
  const taxIdField = register('taxId', {
    onBlur: (event: { target: { value: string } }) => {
      if (isValidTaxId(event.target.value)) setValue('taxId', formatTaxId(event.target.value), { shouldDirty: true })
    },
  })

  return (
    <Panel className={styles.panel}>
      <FormNotice>{notice}</FormNotice>
      <form onSubmit={(event) => void handleSubmit(submit)(event)} noValidate>
        <h2>{texts.title}</h2>
        <p className={styles.intro}>{texts.intro}</p>

        <h3 className={styles.section}>Información general</h3>
        <div className={`${styles.grid} ${styles.general}`}>
          <div className={styles.wide}>
            <TextField label="Nombre comercial o razón social" placeholder="Ej.: Distribuidora del Caribe SRL" required autoComplete="off" {...register('name')}
              error={errors.name?.message} />
          </div>
          <TextField label="RNC o cédula" placeholder="000-00000-0 o 000-0000000-0" required inputMode="numeric" autoComplete="off" {...taxIdField} error={errors.taxId?.message} />
          <TextField label="Persona de contacto" placeholder="Ej.: Laura Méndez" autoComplete="off" {...register('contactName')} error={errors.contactName?.message} />
          <TextField label="Teléfono" placeholder="809-555-1234" type="tel" autoComplete="off" hint={onCredit ? CREDIT_CONTACT_HINT : undefined} {...register('phone')} error={errors.phone?.message} />
          <TextField label="Correo electrónico" placeholder="ventas@proveedor.com.do" type="email" autoComplete="off" {...register('email', { onChange: revalidateContact })} error={errors.email?.message} />
          <div className={styles.wide}>
            <TextField label="Dirección" placeholder="Calle, número y sector" autoComplete="off" {...register('address')} error={errors.address?.message} />
          </div>
        </div>

        <h3 className={styles.section}>Información comercial</h3>
        <div className={`${styles.grid} ${styles.general}`}>
          <SelectField label="Tipo de suministro" required options={options(SUPPLY_TYPES, SUPPLY_TYPE_LABELS)} {...register('supplyType')}
            error={errors.supplyType?.message} />
          <SelectField label="Categoría principal" required options={CATEGORY_OPTIONS} {...register('category')} error={errors.category?.message} />
          <SelectField label="Condición de pago" required options={options(SUPPLIER_PAYMENT_TERMS, SUPPLIER_PAYMENT_TERM_LABELS)}
            {...paymentTermField} error={errors.paymentTerm?.message} />
          <SelectField label="Plazo de crédito" options={CREDIT_TERM_OPTIONS} {...register('creditTermDays')}
            disabled={!onCredit} required={onCredit} error={errors.creditTermDays?.message} />
        </div>

        <div className={`${styles.grid} ${styles.section}`}>
          <SelectField label="Estado del proveedor" required options={options(SUPPLIER_STATUSES, SUPPLIER_STATUS_LABELS)} {...register('status')}
            error={errors.status?.message} />
          <div className={styles.notes}>
            <TextAreaField label="Observaciones" rows={3} maxLength={NOTES_MAX}
              placeholder="Condiciones comerciales, información adicional..." {...register('notes')} error={errors.notes?.message} />
          </div>
        </div>

        <div className={styles.actions}>
          <Button variant="secondary" onClick={onCancel} disabled={saving}>Cancelar</Button>
          <Button type="submit" loading={saving} loadingText="Guardando…" disabled={mode === 'edit' && !isDirty}>{texts.submit}</Button>
        </div>
      </form>
      <UnsavedChangesDialog when={isDirty} />
    </Panel>
  )
}
