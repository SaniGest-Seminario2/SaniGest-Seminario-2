import { useState } from 'react'
import type { UseFormSetError } from 'react-hook-form'
import { useLocation, useNavigate } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { isApiError, isUncertainWrite } from '@/shared/api'
import { applyServerErrors } from '@/shared/forms/applyServerErrors'
import { useLeaveForm } from '@/shared/hooks/useLeaveForm'
import { formatTaxId } from '@/shared/lib/dominicanTaxId'
import { Alert, Button, DetailList, LinkButton, PageHeader, Panel } from '@/shared/ui'
import { useCreateSupplierMutation } from './api/suppliersApi'
import { toCreateSupplierRequest } from './model/mappers'
import { SUPPLIER_FORM_DEFAULTS, SUPPLIER_FORM_FIELDS, type SupplierFormInput, type SupplierFormOutput } from './model/schemas'
import { useSuppliersAccess } from './model/suppliersAccess'
import {
  creditTermLabel, SUPPLIER_CATEGORY_LABELS, SUPPLIER_PAYMENT_TERM_LABELS, SUPPLIER_STATUS_LABELS, SUPPLY_TYPE_LABELS,
  type SupplierBody,
} from './model/types'
import { SupplierForm } from './SupplierForm'
import { SuppliersGuard } from './SuppliersGuard'
import styles from './NewSupplierPage.module.css'

const FORBIDDEN = 'No tienes permiso para registrar proveedores en esta empresa.'
const DUPLICATE = 'Ya existe un proveedor con este documento en la empresa.'
const NOT_AVAILABLE = 'El registro de proveedores no está disponible en este momento.'
const UNAVAILABLE = 'El servicio de proveedores no está disponible. Inténtalo en unos minutos.'
const UNCERTAIN = 'No pudimos confirmar si el proveedor se registró. Antes de intentarlo otra vez, verifica que no exista; '
  + 'si lo repites y ya se guardó, verás un aviso de documento duplicado.'

/** Detrás de VITE_FEATURE_SUPPLIERS: con el flag apagado responde "Página no encontrada". */
export function SuppliersRoute() {
  return <SuppliersGuard need="create"><NewSupplierPage /></SuppliersGuard>
}

/** Con lo que se llega desde una factura recibida: los datos del emisor y a dónde volver. */
type FromInvoice = { supplier?: { name: string; taxId: string }; returnTo?: string }
const useFromInvoice = () => (useLocation().state as FromInvoice | null) ?? {}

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
  const { returnTo } = useFromInvoice()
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
        {returnTo
          ? <LinkButton variant="primary" to={returnTo}>Volver a la factura</LinkButton>
          : <Button onClick={onAnother}>Registrar otro proveedor</Button>}
      </div>
    </Panel>
  )
}

function NewSupplierForm({ onCreated }: { onCreated: (supplier: SupplierBody) => void }) {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { supplier, returnTo } = useFromInvoice()
  const leave = useLeaveForm(returnTo ?? '/suppliers')
  const [createSupplier] = useCreateSupplierMutation()
  const [formError, setFormError] = useState<string | null>(null)

  async function submit(values: SupplierFormOutput, setError: UseFormSetError<SupplierFormInput>) {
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
    }
  }

  return (
    <SupplierForm mode="create" defaultValues={{
      ...SUPPLIER_FORM_DEFAULTS, ...(supplier && { name: supplier.name, taxId: formatTaxId(supplier.taxId) }),
    }} onSubmit={submit} onCancel={leave}
      notice={formError && <Alert variant="error">{formError}</Alert>} />
  )
}
