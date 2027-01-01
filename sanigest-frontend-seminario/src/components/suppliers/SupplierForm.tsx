import { zodResolver } from '@hookform/resolvers/zod'
import type { ReactNode } from 'react'
import { useForm, useWatch, type UseFormSetError } from 'react-hook-form'
import { FormNotice } from '@/components/common/FormNotice'
import { UnsavedChangesDialog } from '@/components/common/UnsavedChangesDialog'
import { CREDIT_CONTACT_HINT } from '@/shared/forms/fieldSchemas'
import { useSingleSubmit } from '@/hooks/common/useSingleSubmit'
import { translator } from '@/shared/i18n'
import { formatTaxId, isValidTaxId } from '@/shared/lib/dominicanTaxId'
import { Button, formStyles as styles, Panel, SelectField, TextAreaField, TextField } from '@/components/ui'
import { NOTES_MAX, supplierSchema, type SupplierFormInput, type SupplierFormOutput } from '@/schemas/suppliers'
import {
  CREDIT_TERM_DAYS, creditTermLabel, SUPPLIER_CATEGORIES, SUPPLIER_CATEGORY_LABELS, SUPPLIER_PAYMENT_TERM_LABELS,
  SUPPLIER_PAYMENT_TERMS, SUPPLIER_STATUS_LABELS, SUPPLIER_STATUSES, SUPPLY_TYPE_LABELS, SUPPLY_TYPES,
} from '@/types/suppliers'

const t = translator('suppliers')
const common = translator('common')
const doc = translator('documents')

const options = <T extends string>(values: readonly T[], labels: Readonly<Record<T, string>>) =>
  values.map((value) => ({ value, label: labels[value] }))

const CATEGORY_OPTIONS = [{ value: '', label: common('selectCategory') }, ...options(SUPPLIER_CATEGORIES, SUPPLIER_CATEGORY_LABELS)]
const CREDIT_TERM_OPTIONS = [
  { value: '', label: t('notApplicable') },
  ...CREDIT_TERM_DAYS.map((days) => ({ value: String(days), label: creditTermLabel(days) })),
]

const TEXTS = {
  create: { title: t('newSupplier'), intro: t('newIntro'), submit: t('saveSupplier') },
  edit: { title: t('editSupplier'), intro: t('editIntro'), submit: common('saveChanges') },
} as const

type SupplierFormProps = {
  mode: 'create' | 'edit'
  defaultValues: SupplierFormInput
  /** Saves and resolves its errors: the field ones with `setError` and the general ones in `notice`. */
  onSubmit: (values: SupplierFormOutput, setError: UseFormSetError<SupplierFormInput>) => Promise<void>
  /** Leaves the form; if there are changes, `UnsavedChangesDialog` intercepts the navigation and asks for confirmation. */
  onCancel: () => void
  notice?: ReactNode
}

/** `#editor-proveedor` of the mockup: the same fields and rules for creation and edit. */
export function SupplierForm({ mode, defaultValues, onSubmit, onCancel, notice }: SupplierFormProps) {
  const texts = TEXTS[mode]
  const {
    control, register, handleSubmit, setError, setValue, clearErrors, trigger, getFieldState,
    formState: { errors, isDirty },
  } = useForm<SupplierFormInput, unknown, SupplierFormOutput>({ resolver: zodResolver(supplierSchema), defaultValues })
  const [submit, saving] = useSingleSubmit((values: SupplierFormOutput) => onSubmit(values, setError))

  const paymentTerm = useWatch({ control, name: 'paymentTerm' })
  const onCredit = paymentTerm !== 'CASH'

  /** The phone number may show an error because of the email or the payment condition: when they change it is revalidated if it already had one. */
  function revalidateContact() {
    if (getFieldState('phone').error) void trigger('phone')
  }

  // Rule of proveedores.js: with Contado the term is disabled and goes back to "No aplica".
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
      <form className={styles.sections} onSubmit={(event) => void handleSubmit(submit)(event)} noValidate>
        <h2>{texts.title}</h2>
        <p className={styles.intro}>{texts.intro}</p>

        <h3>{doc('generalInfo')}</h3>
        <div className={styles.grid}>
          <div className={styles.wide}>
            <TextField label={t('name')} placeholder={common('companyExample')} required autoComplete="off" {...register('name')}
              error={errors.name?.message} />
          </div>
          <TextField label={t('taxId')} placeholder={t('taxIdExample')} required inputMode="numeric" autoComplete="off" {...taxIdField} error={errors.taxId?.message} />
          <TextField label={t('contactPerson')} placeholder={t('contactExample')} autoComplete="off" {...register('contactName')} error={errors.contactName?.message} />
          <TextField label={common('phone')} placeholder="809-555-1234" type="tel" autoComplete="off" hint={onCredit ? CREDIT_CONTACT_HINT : undefined} {...register('phone')} error={errors.phone?.message} />
          <TextField label={common('email')} placeholder={t('emailExample')} type="email" autoComplete="off" {...register('email', { onChange: revalidateContact })} error={errors.email?.message} />
          <div className={styles.wide}>
            <TextField label={common('address')} placeholder={common('addressPlaceholder')} autoComplete="off" {...register('address')} error={errors.address?.message} />
          </div>
        </div>

        <h3>{common('businessInfo')}</h3>
        <div className={styles.grid}>
          <SelectField label={t('supplyType')} required options={options(SUPPLY_TYPES, SUPPLY_TYPE_LABELS)} {...register('supplyType')}
            error={errors.supplyType?.message} />
          <SelectField label={t('mainCategory')} required options={CATEGORY_OPTIONS} {...register('category')} error={errors.category?.message} />
          <SelectField label={doc('paymentCondition')} required options={options(SUPPLIER_PAYMENT_TERMS, SUPPLIER_PAYMENT_TERM_LABELS)}
            {...paymentTermField} error={errors.paymentTerm?.message} />
          <SelectField label={t('creditTerm')} options={CREDIT_TERM_OPTIONS} {...register('creditTermDays')}
            disabled={!onCredit} required={onCredit} error={errors.creditTermDays?.message} />
        </div>

        <h3>{common('additionalInfo')}</h3>
        <div className={styles.grid}>
          <SelectField label={t('supplierStatus')} required options={options(SUPPLIER_STATUSES, SUPPLIER_STATUS_LABELS)} {...register('status')}
            error={errors.status?.message} />
          <div className={styles.wide}>
            <TextAreaField label={doc('remarks')} rows={3} maxLength={NOTES_MAX}
              placeholder={t('notesPlaceholder')} {...register('notes')} error={errors.notes?.message} />
          </div>
        </div>

        <div className={styles.actions}>
          <Button variant="secondary" onClick={onCancel} disabled={saving}>{common('cancel')}</Button>
          <Button type="submit" loading={saving} loadingText={common('saving')} disabled={mode === 'edit' && !isDirty}>{texts.submit}</Button>
        </div>
      </form>
      <UnsavedChangesDialog when={isDirty} />
    </Panel>
  )
}
