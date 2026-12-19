import { zodResolver } from '@hookform/resolvers/zod'
import { useRef, useState } from 'react'
import { useForm, useWatch } from 'react-hook-form'
import { useLocation, useNavigate } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { isApiError, isUncertainWrite } from '@/shared/api'
import { applyServerErrors } from '@/shared/forms/applyServerErrors'
import { formatTaxId, isValidTaxId } from '@/shared/lib/dominicanTaxId'
import {
  Alert, Button, ConfirmDialog, DetailList, LinkButton, PageHeader, Panel, SelectField, TextAreaField, TextField,
} from '@/shared/ui'
import { useCreateSupplierMutation } from './api/suppliersApi'
import { toCreateSupplierRequest } from './model/mappers'
import {
  NOTES_MAX, SUPPLIER_FORM_DEFAULTS, SUPPLIER_FORM_FIELDS, supplierSchema, type SupplierFormInput, type SupplierFormOutput,
} from './model/schemas'
import { useSuppliersAccess } from './model/suppliersAccess'
import { SuppliersGuard } from './SuppliersGuard'
import type { FromSuppliersList } from './SuppliersListPage'
import {
  CREDIT_TERM_DAYS, creditTermLabel, SUPPLIER_CATEGORIES, SUPPLIER_CATEGORY_LABELS, SUPPLIER_PAYMENT_TERM_LABELS,
  SUPPLIER_PAYMENT_TERMS, SUPPLIER_STATUS_LABELS, SUPPLIER_STATUSES, SUPPLY_TYPE_LABELS, SUPPLY_TYPES, type SupplierBody,
} from './model/types'
import styles from './NewSupplierPage.module.css'

const FORBIDDEN = 'No tienes permiso para registrar proveedores en esta empresa.'
const DUPLICATE = 'Ya existe un proveedor con este documento en la empresa.'
const NOT_AVAILABLE = 'El registro de proveedores aún no está disponible.'
const UNAVAILABLE = 'El servicio de proveedores no está disponible. Inténtalo en unos minutos.'
const UNCERTAIN = 'No pudimos confirmar si el proveedor se registró. Antes de intentarlo otra vez, verifica que no exista; '
  + 'si lo repites y ya se guardó, verás un aviso de documento duplicado.'

const options = <T extends string>(values: readonly T[], labels: Readonly<Record<T, string>>) =>
  values.map((value) => ({ value, label: labels[value] }))

const CATEGORY_OPTIONS = [{ value: '', label: 'Seleccionar categoría' }, ...options(SUPPLIER_CATEGORIES, SUPPLIER_CATEGORY_LABELS)]
const CREDIT_TERM_OPTIONS = [
  { value: '', label: 'No aplica' },
  ...CREDIT_TERM_DAYS.map((days) => ({ value: String(days), label: creditTermLabel(days) })),
]

/** Detrás de VITE_FEATURE_SUPPLIERS: con el flag apagado responde "Página no encontrada". */
export function SuppliersRoute() {
  return <SuppliersGuard need="create"><NewSupplierPage /></SuppliersGuard>
}

/** `#editor-proveedor` de la maqueta (pages/proveedores.html), sin los suministros ni las categorías editables. */
export function NewSupplierPage() {
  const [created, setCreated] = useState<SupplierBody | null>(null)
  // La `key` remonta el formulario vacío al registrar otro proveedor.
  const [formKey, setFormKey] = useState(0)
  return (
    <>
      <PageHeader title="Proveedores" description="Consulta la información de proveedores." />
      {created
        ? <CreatedSupplier supplier={created} onAnother={() => { setCreated(null); setFormKey((k) => k + 1) }} />
        : <NewSupplierForm key={formKey} onCreated={setCreated} />}
    </>
  )
}

function CreatedSupplier({ supplier, onAnother }: { supplier: SupplierBody; onAnother: () => void }) {
  const navigate = useNavigate()
  const { canRead } = useSuppliersAccess()
  return (
    <Panel as="article" className={styles.panel}>
      <Alert variant="success">Proveedor registrado correctamente</Alert>
      <DetailList items={[
        { label: 'Nombre comercial o razón social', value: supplier.name },
        { label: 'RNC o cédula', value: supplier.taxId ? formatTaxId(supplier.taxId) : null },
        { label: 'Persona de contacto', value: supplier.contactName },
        { label: 'Teléfono', value: supplier.phone },
        { label: 'Correo electrónico', value: supplier.email },
        { label: 'Tipo de suministro', value: supplier.supplyType ? SUPPLY_TYPE_LABELS[supplier.supplyType] : null },
        { label: 'Categoría principal', value: supplier.category ? SUPPLIER_CATEGORY_LABELS[supplier.category] : null },
        { label: 'Condición de pago', value: supplier.paymentTerm ? SUPPLIER_PAYMENT_TERM_LABELS[supplier.paymentTerm] : null },
        { label: 'Plazo de crédito', value: supplier.creditTermDays ? creditTermLabel(supplier.creditTermDays) : null },
        { label: 'Estado', value: supplier.status ? SUPPLIER_STATUS_LABELS[supplier.status] : null },
      ]} />
      <div className={styles.actions}>
        <Button variant="secondary" onClick={() => navigate('/')}>Ir al inicio</Button>
        {canRead && <LinkButton to="/suppliers">Ver proveedores</LinkButton>}
        <Button onClick={onAnother}>Registrar otro proveedor</Button>
      </div>
    </Panel>
  )
}

function NewSupplierForm({ onCreated }: { onCreated: (supplier: SupplierBody) => void }) {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const navigate = useNavigate()
  const location = useLocation()
  const [createSupplier, { isLoading }] = useCreateSupplierMutation()
  const [formError, setFormError] = useState<string | null>(null)
  const [confirmingCancel, setConfirmingCancel] = useState(false)
  // Candado síncrono contra el doble envío: `isLoading` cambia en el siguiente render y el POST no es idempotente.
  const submitting = useRef(false)
  const {
    control, register, handleSubmit, setError, setValue, clearErrors,
    formState: { errors, isDirty },
  } = useForm<SupplierFormInput, unknown, SupplierFormOutput>({
    resolver: zodResolver(supplierSchema),
    defaultValues: SUPPLIER_FORM_DEFAULTS,
  })

  const paymentTerm = useWatch({ control, name: 'paymentTerm' })
  const onCredit = paymentTerm !== 'CASH'

  async function submit(values: SupplierFormOutput) {
    if (submitting.current) return
    submitting.current = true
    setFormError(null)
    try {
      onCreated(await createSupplier({ companyId, body: toCreateSupplierRequest(values) }).unwrap())
    } catch (error) {
      if (isUncertainWrite(error)) setFormError(UNCERTAIN)
      else if (isApiError(error) && error.status === 403) setFormError(FORBIDDEN)
      else if (isApiError(error) && error.status === 404) setFormError(NOT_AVAILABLE)
      else if (isApiError(error) && error.status === 409) setError('taxId', { type: 'server', message: DUPLICATE }, { shouldFocus: true })
      else if (isApiError(error) && error.status === 503) setFormError(UNAVAILABLE)
      else setFormError(applyServerErrors(error, setError, SUPPLIER_FORM_FIELDS))
    } finally {
      submitting.current = false
    }
  }

  function leave() {
    // Si se llegó desde el listado, se vuelve a él (con sus filtros) aunque haya historial de por medio.
    const from = (location.state as Partial<FromSuppliersList> | null)?.from
    if (typeof from === 'string' && from.startsWith('/suppliers')) {
      navigate(from)
      return
    }
    // Sin historial propio (pestaña nueva, enlace directo) se vuelve al inicio.
    const idx = (window.history.state as { idx?: number } | null)?.idx ?? 0
    if (idx > 0) navigate(-1)
    else navigate('/')
  }

  // Regla de proveedores.js: con Contado el plazo se deshabilita y vuelve a "No aplica".
  const paymentTermField = register('paymentTerm', {
    onChange: (event: { target: { value: string } }) => {
      if (event.target.value === 'CASH') {
        setValue('creditTermDays', '', { shouldDirty: true })
        clearErrors('creditTermDays')
      }
    },
  })
  const taxIdField = register('taxId', {
    onBlur: (event: { target: { value: string } }) => {
      if (isValidTaxId(event.target.value)) setValue('taxId', formatTaxId(event.target.value), { shouldDirty: true })
    },
  })

  return (
    <Panel className={styles.panel}>
      {formError && <Alert variant="error">{formError}</Alert>}
      <form onSubmit={(event) => void handleSubmit(submit)(event)} noValidate>
        <h2>Nuevo proveedor</h2>
        <p className={styles.intro}>Registra la información comercial de tu proveedor.</p>

        <h3 className={styles.section}>Información general</h3>
        <div className={`${styles.grid} ${styles.general}`}>
          <div className={styles.wide}>
            <TextField label="Nombre comercial o razón social" placeholder="Ej.: Distribuidora del Caribe SRL" required autoComplete="off" {...register('name')}
              error={errors.name?.message} />
          </div>
          <TextField label="RNC o cédula" placeholder="000-00000-0 o 000-0000000-0" inputMode="numeric" autoComplete="off" {...taxIdField} error={errors.taxId?.message} />
          <TextField label="Persona de contacto" placeholder="Ej.: Laura Méndez" autoComplete="off" {...register('contactName')} error={errors.contactName?.message} />
          <TextField label="Teléfono" placeholder="809-555-1234" type="tel" autoComplete="off" {...register('phone')} error={errors.phone?.message} />
          <TextField label="Correo electrónico" placeholder="ventas@proveedor.com.do" type="email" autoComplete="off" {...register('email')} error={errors.email?.message} />
          <div className={styles.wide}>
            <TextField label="Dirección" placeholder="Calle, número y sector" autoComplete="off" {...register('address')} error={errors.address?.message} />
          </div>
        </div>

        <h3 className={styles.section}>Información comercial</h3>
        <div className={`${styles.grid} ${styles.general}`}>
          <SelectField label="Tipo de suministro" options={options(SUPPLY_TYPES, SUPPLY_TYPE_LABELS)} {...register('supplyType')}
            error={errors.supplyType?.message} />
          <SelectField label="Categoría principal" options={CATEGORY_OPTIONS} {...register('category')} error={errors.category?.message} />
          <SelectField label="Condición de pago" options={options(SUPPLIER_PAYMENT_TERMS, SUPPLIER_PAYMENT_TERM_LABELS)}
            {...paymentTermField} error={errors.paymentTerm?.message} />
          <SelectField label="Plazo de crédito" options={CREDIT_TERM_OPTIONS} {...register('creditTermDays')}
            disabled={!onCredit} required={onCredit} error={errors.creditTermDays?.message} />
        </div>

        <div className={`${styles.grid} ${styles.section}`}>
          <SelectField label="Estado del proveedor" options={options(SUPPLIER_STATUSES, SUPPLIER_STATUS_LABELS)} {...register('status')}
            error={errors.status?.message} />
          <div className={styles.notes}>
            <TextAreaField label="Observaciones" rows={3} maxLength={NOTES_MAX}
              placeholder="Condiciones comerciales, información adicional..." {...register('notes')} error={errors.notes?.message} />
          </div>
        </div>

        <div className={styles.actions}>
          <Button variant="secondary" onClick={() => (isDirty ? setConfirmingCancel(true) : leave())} disabled={isLoading}>Cancelar</Button>
          <Button type="submit" loading={isLoading} loadingText="Guardando…">Guardar proveedor</Button>
        </div>
      </form>
      <ConfirmDialog open={confirmingCancel} title="¿Descartar los cambios?" danger
        description={<p>Los datos que escribiste no se guardarán.</p>}
        confirmLabel="Descartar" cancelLabel="Seguir editando"
        onConfirm={() => { setConfirmingCancel(false); leave() }} onCancel={() => setConfirmingCancel(false)} />
    </Panel>
  )
}
