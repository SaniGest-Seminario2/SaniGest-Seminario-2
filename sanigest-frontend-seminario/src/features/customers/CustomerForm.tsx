import { zodResolver } from '@hookform/resolvers/zod'
import type { ReactNode } from 'react'
import { useForm, useWatch, type UseFormSetError } from 'react-hook-form'
import { FormNotice } from '@/shared/components/FormNotice'
import { UnsavedChangesDialog } from '@/shared/components/UnsavedChangesDialog'
import { CREDIT_CONTACT_HINT } from '@/shared/forms/fieldSchemas'
import { useSingleSubmit } from '@/shared/hooks/useSingleSubmit'
import { translator } from '@/shared/i18n'
import { countryOptions, DEFAULT_COUNTRY } from '@/shared/lib/countries'
import { municipalityOptions, provinceOptions } from '@/shared/lib/dominicanPlaces'
import { formatTaxId, isValidRnc, isValidTaxId } from '@/shared/lib/dominicanTaxId'
import { Button, formStyles as form, Panel, SelectField, TextAreaField, TextField } from '@/shared/ui'
import {
  CATEGORIES, CUSTOMER_TYPES, customerSchema, FISCAL_RECEIPT_TYPES, PAYMENT_TERMS, STATUSES, type CustomerFormInput,
  type CustomerFormOutput,
} from './model/schemas'
import {
  CATEGORY_LABELS, CUSTOMER_STATUS_LABELS, CUSTOMER_TYPE_LABELS, FISCAL_RECEIPT_LABELS, FISCAL_RECEIPT_SERIES,
  PAYMENT_TERM_LABELS, TAX_ID_REQUIRED,
} from './model/types'
import styles from './NewCustomerPage.module.css'

const t = translator('customers')
const common = translator('common')
const doc = translator('documents')

const NOTES_MAX = 1000

const options = <T extends string>(values: readonly T[], labels: Readonly<Record<T, string>>) =>
  values.map((value) => ({ value, label: labels[value] }))

const TEXTS = {
  create: { title: t('newCustomer'), submit: t('saveCustomer') },
  edit: { title: t('editCustomer'), submit: common('saveChanges') },
} as const

type CustomerFormProps = {
  mode: 'create' | 'edit'
  defaultValues: CustomerFormInput
  /** Guarda y resuelve sus errores: los de campo con `setError` y los generales en `notice`. */
  onSubmit: (values: CustomerFormOutput, setError: UseFormSetError<CustomerFormInput>) => Promise<void>
  /** Sale del formulario; si hay cambios, `UnsavedChangesDialog` intercepta la navegación y pide confirmación. */
  onCancel: () => void
  notice?: ReactNode
}

/** `#editor-cliente` de la maqueta: los mismos campos y reglas para el alta y la edición. */
export function CustomerForm({ mode, defaultValues, onSubmit, onCancel, notice }: CustomerFormProps) {
  const texts = TEXTS[mode]
  const {
    control, register, handleSubmit, setError, setValue, trigger, getValues, getFieldState,
    formState: { errors, isDirty, isSubmitted },
  } = useForm<CustomerFormInput, unknown, CustomerFormOutput>({ resolver: zodResolver(customerSchema), defaultValues })
  const [submit, saving] = useSingleSubmit((values: CustomerFormOutput) => onSubmit(values, setError))

  const [customerType, fiscalReceiptType, taxId, paymentTerm, notes = '', country, province] = useWatch({
    control, name: ['customerType', 'fiscalReceiptType', 'taxId', 'paymentTerm', 'notes', 'country', 'province'],
  })
  // Las listas son dominicanas: la dirección de otro país se escribe.
  const dominican = country === DEFAULT_COUNTRY || country === ''
  const savedPlace = { province: defaultValues.province, municipality: defaultValues.municipality }
  const isLegal = customerType === 'LEGAL_ENTITY'
  const taxIdRequired = TAX_ID_REQUIRED.has(fiscalReceiptType)

  /**
   * Tipo y comprobante cambian las reglas del documento: se revalida si ya tenía valor o error, o si ya se intentó
   * enviar (para que aparezca "Es obligatorio para el comprobante…" sin otro intento).
   */
  function revalidateTaxId() {
    if (isSubmitted || getValues('taxId').trim() !== '' || getFieldState('taxId').error) void trigger('taxId')
  }

  /** El teléfono puede dar error por el correo o la condición de pago: al cambiarlos se revalida si ya lo tenía. */
  function revalidateContact() {
    if (getFieldState('primaryPhone').error) void trigger('primaryPhone')
  }

  const countryField = register('country', {
    onChange: () => {
      setValue('province', '', { shouldDirty: true })
      setValue('municipality', '', { shouldDirty: true })
    },
  })
  const typeField = register('customerType', { onChange: revalidateTaxId })
  const receiptField = register('fiscalReceiptType', { onChange: revalidateTaxId })
  const taxIdField = register('taxId', {
    onBlur: (event: { target: { value: string } }) => {
      const value = event.target.value
      const valid = isLegal ? isValidRnc(value) : isValidTaxId(value)
      if (valid) setValue('taxId', formatTaxId(value), { shouldDirty: true })
    },
  })

  return (
    <Panel as="article" className={form.panel}>
      <FormNotice>{notice}</FormNotice>
      <form className={form.sections} onSubmit={(event) => void handleSubmit(submit)(event)} noValidate>
        <h2>{texts.title}</h2>
        <h3>{doc('generalInfo')}</h3>
        <div className={form.grid}>
          <SelectField label={t('customerType')} required options={options(CUSTOMER_TYPES, CUSTOMER_TYPE_LABELS)} {...typeField}
            error={errors.customerType?.message} />
          <TextField label={isLegal ? t('companyName') : t('fullName')} placeholder={isLegal ? common('companyExample') : t('personExample')} required autoComplete="off" {...register('fullName')}
            error={errors.fullName?.message} />
          <TextField label={isLegal ? 'RNC' : t('taxId')} placeholder={isLegal ? '000-00000-0' : t('taxIdExample')} required={taxIdRequired} inputMode="numeric" autoComplete="off"
            {...taxIdField} error={errors.taxId?.message}
            hint={taxIdRequired && !taxId?.trim()
              ? t('receiptNeedsTaxId', { series: FISCAL_RECEIPT_SERIES[fiscalReceiptType] })
              : undefined} />
          <TextField label={t('mainPhone')} placeholder="809-555-1234" type="tel" autoComplete="off" hint={paymentTerm === 'CASH' ? undefined : CREDIT_CONTACT_HINT} {...register('primaryPhone')} error={errors.primaryPhone?.message} />
          <TextField label={common('email')} placeholder={t('emailExample')} type="email" autoComplete="off" {...register('email', { onChange: revalidateContact })} error={errors.email?.message} />
          <TextField label={t('otherPhone')} placeholder="829-555-1234" type="tel" autoComplete="off" {...register('secondaryPhone')} error={errors.secondaryPhone?.message} />
        </div>

        <h3>{t('billingAddress')}</h3>
        <div className={form.grid}>
          <div className={form.wide}>
            <TextField label={common('address')} placeholder={common('addressPlaceholder')} autoComplete="off" {...register('address')} error={errors.address?.message} />
          </div>
          {dominican ? (
            <>
              <SelectField label={t('province')} options={provinceOptions(savedPlace)} error={errors.province?.message}
                {...register('province', { onChange: () => setValue('municipality', '', { shouldDirty: true }) })} />
              <SelectField label={t('municipality')} options={municipalityOptions(province, savedPlace)} {...register('municipality')} error={errors.municipality?.message} />
            </>
          ) : (
            <>
              <TextField label={t('provinceOrState')} {...register('province')} error={errors.province?.message} />
              <TextField label={t('city')} {...register('municipality')} error={errors.municipality?.message} />
            </>
          )}
          {/* Sin opción vacía: el contrato usa República Dominicana si el país no se envía. */}
          <SelectField label={t('country')} required options={countryOptions(defaultValues.country)} {...countryField} error={errors.country?.message} />
        </div>

        <h3>{t('fiscalInfo')}</h3>
        <div className={form.grid}>
          <SelectField label={t('usualReceipt')} required options={options(FISCAL_RECEIPT_TYPES, FISCAL_RECEIPT_LABELS)} {...receiptField}
            error={errors.fiscalReceiptType?.message} />
          <SelectField label={doc('paymentCondition')} required options={options(PAYMENT_TERMS, PAYMENT_TERM_LABELS)} {...register('paymentTerm', { onChange: revalidateContact })}
            error={errors.paymentTerm?.message} />
        </div>

        <h3>{common('additionalInfo')}</h3>
        <div className={form.grid}>
          <SelectField label={common('category')} required options={options(CATEGORIES, CATEGORY_LABELS)} {...register('category')} error={errors.category?.message} />
          <SelectField label={doc('status')} required options={options(STATUSES, CUSTOMER_STATUS_LABELS)} {...register('status')} error={errors.status?.message} />
          <div className={form.wide}>
            <TextAreaField label={doc('remarks')} placeholder={t('notesPlaceholder')} rows={3} maxLength={NOTES_MAX} {...register('notes')} error={errors.notes?.message} />
            <p className={styles.counter} aria-live="polite">{notes.length}/{NOTES_MAX}</p>
          </div>
        </div>

        <div className={form.actions}>
          <Button variant="secondary" onClick={onCancel} disabled={saving}>{common('cancel')}</Button>
          <Button type="submit" loading={saving} loadingText={common('saving')} disabled={mode === 'edit' && !isDirty}>{texts.submit}</Button>
        </div>
      </form>
      <UnsavedChangesDialog when={isDirty} />
    </Panel>
  )
}
