import { zodResolver } from '@hookform/resolvers/zod'
import { useRef, useState } from 'react'
import { useForm, useWatch } from 'react-hook-form'
import { useNavigate } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { isApiError, isUncertainWrite } from '@/shared/api'
import { applyServerErrors } from '@/shared/forms/applyServerErrors'
import { formatTaxId, isValidRnc, isValidTaxId } from '@/shared/lib/dominicanTaxId'
import {
  Alert, Button, ConfirmDialog, DetailList, PageHeader, Panel, SelectField, TextAreaField, TextField,
} from '@/shared/ui'
import { useCreateCustomerMutation } from './api/customersApi'
import { toCreateCustomerRequest } from './model/mappers'
import {
  CATEGORIES, CUSTOMER_FORM_DEFAULTS, CUSTOMER_FORM_FIELDS, CUSTOMER_TYPES, customerSchema, FISCAL_RECEIPT_TYPES,
  PAYMENT_TERMS, STATUSES, type CustomerFormInput, type CustomerFormOutput,
} from './model/schemas'
import {
  CATEGORY_LABELS, CUSTOMER_STATUS_LABELS, CUSTOMER_TYPE_LABELS, FISCAL_RECEIPT_LABELS, FISCAL_RECEIPT_SERIES,
  PAYMENT_TERM_LABELS, TAX_ID_REQUIRED, type CustomerBody,
} from './model/types'
import styles from './NewCustomerPage.module.css'

const NOTES_MAX = 1000
const FORBIDDEN = 'No tienes permiso para registrar clientes en esta empresa.'
const DUPLICATE = 'Ya existe un cliente con este documento en la empresa.'
const UNAVAILABLE = 'El servicio de clientes no está disponible. Inténtalo en unos minutos.'
const UNCERTAIN = 'No pudimos confirmar si el cliente se registró. Antes de intentarlo otra vez, verifica que no exista; '
  + 'si lo repites y ya se guardó, verás un aviso de documento duplicado.'

const options = <T extends string>(values: readonly T[], labels: Readonly<Record<T, string>>) =>
  values.map((value) => ({ value, label: labels[value] }))

export function NewCustomerPage() {
  const [created, setCreated] = useState<CustomerBody | null>(null)
  // La `key` remonta el formulario vacío al registrar otro cliente.
  const [formKey, setFormKey] = useState(0)
  return (
    <>
      <PageHeader title="Clientes" description="Registra los clientes de tu empresa." />
      {created
        ? <CreatedCustomer customer={created} onAnother={() => { setCreated(null); setFormKey((k) => k + 1) }} />
        : <NewCustomerForm key={formKey} onCreated={setCreated} />}
    </>
  )
}

function CreatedCustomer({ customer, onAnother }: { customer: CustomerBody; onAnother: () => void }) {
  const navigate = useNavigate()
  return (
    <Panel as="article" className={styles.panel}>
      <Alert variant="success">Cliente registrado correctamente</Alert>
      <DetailList items={[
        { label: 'Tipo de cliente', value: CUSTOMER_TYPE_LABELS[customer.customerType] },
        { label: customer.customerType === 'LEGAL_ENTITY' ? 'Razón social' : 'Nombre completo', value: customer.fullName },
        { label: 'Documento', value: customer.taxId ? formatTaxId(customer.taxId) : null },
        { label: 'Comprobante habitual', value: FISCAL_RECEIPT_LABELS[customer.fiscalReceiptType] },
        { label: 'Condición de pago', value: PAYMENT_TERM_LABELS[customer.paymentTerm] },
        { label: 'Categoría', value: CATEGORY_LABELS[customer.category] },
        { label: 'Estado', value: CUSTOMER_STATUS_LABELS[customer.status] },
        { label: 'Teléfono principal', value: customer.primaryPhone },
        { label: 'Correo electrónico', value: customer.email },
      ]} />
      <div className={styles.actions}>
        <Button variant="secondary" onClick={() => navigate('/')}>Ir al inicio</Button>
        <Button onClick={onAnother}>Registrar otro cliente</Button>
      </div>
    </Panel>
  )
}

function NewCustomerForm({ onCreated }: { onCreated: (customer: CustomerBody) => void }) {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const navigate = useNavigate()
  const [createCustomer, { isLoading }] = useCreateCustomerMutation()
  const [formError, setFormError] = useState<string | null>(null)
  const [confirmingCancel, setConfirmingCancel] = useState(false)
  // Candado síncrono contra el doble envío: `isLoading` cambia en el siguiente render y el POST no es idempotente.
  const submitting = useRef(false)
  const {
    control, register, handleSubmit, setError, setValue, trigger, getValues, getFieldState,
    formState: { errors, isDirty, isSubmitted },
  } = useForm<CustomerFormInput, unknown, CustomerFormOutput>({
    resolver: zodResolver(customerSchema),
    defaultValues: CUSTOMER_FORM_DEFAULTS,
  })

  const [customerType, fiscalReceiptType, taxId, notes = ''] = useWatch({
    control, name: ['customerType', 'fiscalReceiptType', 'taxId', 'notes'],
  })
  const isLegal = customerType === 'LEGAL_ENTITY'
  const taxIdRequired = TAX_ID_REQUIRED.has(fiscalReceiptType)

  /**
   * Tipo y comprobante cambian las reglas del documento: se revalida si ya tenía valor o error, o si ya se intentó
   * enviar (para que aparezca "Es obligatorio para el comprobante…" sin otro intento).
   */
  function revalidateTaxId() {
    if (isSubmitted || getValues('taxId').trim() !== '' || getFieldState('taxId').error) void trigger('taxId')
  }

  async function submit(values: CustomerFormOutput) {
    if (submitting.current) return
    submitting.current = true
    setFormError(null)
    try {
      onCreated(await createCustomer({ companyId, body: toCreateCustomerRequest(values) }).unwrap())
    } catch (error) {
      if (isUncertainWrite(error)) setFormError(UNCERTAIN)
      else if (isApiError(error) && error.status === 403) setFormError(FORBIDDEN)
      else if (isApiError(error) && error.status === 409) setError('taxId', { type: 'server', message: DUPLICATE }, { shouldFocus: true })
      else if (isApiError(error) && error.status === 503) setFormError(UNAVAILABLE)
      else setFormError(applyServerErrors(error, setError, CUSTOMER_FORM_FIELDS))
    } finally {
      submitting.current = false
    }
  }

  function leave() {
    // Sin historial propio (pestaña nueva, enlace directo) se vuelve al inicio.
    const idx = (window.history.state as { idx?: number } | null)?.idx ?? 0
    if (idx > 0) navigate(-1)
    else navigate('/')
  }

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
    <Panel as="article" className={styles.panel}>
      <h2>Nuevo cliente</h2>
      {formError && <Alert variant="error">{formError}</Alert>}
      <form onSubmit={(event) => void handleSubmit(submit)(event)} noValidate>
        <h3>Información general</h3>
        <div className={styles.grid}>
          <SelectField label="Tipo de cliente" options={options(CUSTOMER_TYPES, CUSTOMER_TYPE_LABELS)} {...typeField}
            error={errors.customerType?.message} />
          <TextField label={isLegal ? 'Razón social' : 'Nombre completo'} placeholder={isLegal ? 'Ej.: Distribuidora del Caribe SRL' : 'Ej.: Juan Pérez'} required autoComplete="off" {...register('fullName')}
            error={errors.fullName?.message} />
          <TextField label={isLegal ? 'RNC' : 'Cédula o RNC'} placeholder={isLegal ? '000-00000-0' : '000-0000000-0 o 000-00000-0'} required={taxIdRequired} inputMode="numeric" autoComplete="off"
            {...taxIdField} error={errors.taxId?.message}
            hint={taxIdRequired && !taxId?.trim()
              ? `El comprobante ${FISCAL_RECEIPT_SERIES[fiscalReceiptType]} requiere el RNC o la cédula del cliente.`
              : undefined} />
          <TextField label="Teléfono principal" placeholder="809-555-1234" type="tel" autoComplete="off" {...register('primaryPhone')} error={errors.primaryPhone?.message} />
          <TextField label="Correo electrónico" placeholder="cliente@ejemplo.com" type="email" autoComplete="off" {...register('email')} error={errors.email?.message} />
          <TextField label="Teléfono alternativo" placeholder="829-555-1234" type="tel" autoComplete="off" {...register('secondaryPhone')} error={errors.secondaryPhone?.message} />
        </div>

        <h3 className={styles.section}>Dirección de facturación</h3>
        <div className={styles.grid}>
          <div className={styles.wide}>
            <TextField label="Dirección" placeholder="Calle, número y sector" autoComplete="off" {...register('address')} error={errors.address?.message} />
          </div>
          <TextField label="Provincia" placeholder="Ej.: Santiago" {...register('province')} error={errors.province?.message} />
          <TextField label="Municipio" placeholder="Ej.: Santiago de los Caballeros" {...register('municipality')} error={errors.municipality?.message} />
          <TextField label="País" placeholder="Ej.: República Dominicana" {...register('country')} error={errors.country?.message} />
        </div>

        <h3 className={styles.section}>Información fiscal y comercial</h3>
        <div className={styles.grid}>
          <SelectField label="Comprobante habitual" options={options(FISCAL_RECEIPT_TYPES, FISCAL_RECEIPT_LABELS)} {...receiptField}
            error={errors.fiscalReceiptType?.message} />
          <SelectField label="Condición de pago" options={options(PAYMENT_TERMS, PAYMENT_TERM_LABELS)} {...register('paymentTerm')}
            error={errors.paymentTerm?.message} />
        </div>

        <h3 className={styles.section}>Información adicional</h3>
        <div className={styles.grid}>
          <SelectField label="Categoría" options={options(CATEGORIES, CATEGORY_LABELS)} {...register('category')} error={errors.category?.message} />
          <SelectField label="Estado" options={options(STATUSES, CUSTOMER_STATUS_LABELS)} {...register('status')} error={errors.status?.message} />
        </div>

        <div className={styles.notes}>
          <TextAreaField label="Observaciones" placeholder="Preferencias, horarios de entrega, información adicional..." rows={3} maxLength={NOTES_MAX} {...register('notes')} error={errors.notes?.message} />
          <p className={styles.counter} aria-live="polite">{notes.length}/{NOTES_MAX}</p>
        </div>

        <div className={styles.actions}>
          <Button variant="secondary" onClick={() => (isDirty ? setConfirmingCancel(true) : leave())} disabled={isLoading}>Cancelar</Button>
          <Button type="submit" loading={isLoading} loadingText="Guardando…">Guardar cliente</Button>
        </div>
      </form>
      <ConfirmDialog open={confirmingCancel} title="¿Descartar los cambios?" danger
        description={<p>Los datos que escribiste no se guardarán.</p>}
        confirmLabel="Descartar" cancelLabel="Seguir editando"
        onConfirm={() => { setConfirmingCancel(false); leave() }} onCancel={() => setConfirmingCancel(false)} />
    </Panel>
  )
}
