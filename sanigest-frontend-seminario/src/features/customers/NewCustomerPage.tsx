import { useState } from 'react'
import type { UseFormSetError } from 'react-hook-form'
import { useLocation, useNavigate } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { isApiError, isUncertainWrite } from '@/shared/api'
import { applyServerErrors } from '@/shared/forms/applyServerErrors'
import { formatTaxId } from '@/shared/lib/dominicanTaxId'
import type { FromList } from '@/shared/lib/recordNavigation'
import { Alert, Button, DetailList, LinkButton, PageHeader, Panel } from '@/shared/ui'
import { useCreateCustomerMutation } from './api/customersApi'
import { CustomerForm } from './CustomerForm'
import { useCustomersAccess } from './model/customersAccess'
import { toCreateCustomerRequest } from './model/mappers'
import { CUSTOMER_FORM_DEFAULTS, CUSTOMER_FORM_FIELDS, type CustomerFormInput, type CustomerFormOutput } from './model/schemas'
import {
  CATEGORY_LABELS, CUSTOMER_STATUS_LABELS, CUSTOMER_TYPE_LABELS, FISCAL_RECEIPT_LABELS, PAYMENT_TERM_LABELS,
  type CustomerBody,
} from './model/types'
import styles from './NewCustomerPage.module.css'

const FORBIDDEN = 'No tienes permiso para registrar clientes en esta empresa.'
const DUPLICATE = 'Ya existe un cliente con este documento en la empresa.'
const UNAVAILABLE = 'El servicio de clientes no está disponible. Inténtalo en unos minutos.'
const UNCERTAIN = 'No pudimos confirmar si el cliente se registró. Antes de intentarlo otra vez, verifica que no exista; '
  + 'si lo repites y ya se guardó, verás un aviso de documento duplicado.'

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
  const { canRead } = useCustomersAccess()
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
        {canRead && <LinkButton to="/customers">Ver clientes</LinkButton>}
        <Button onClick={onAnother}>Registrar otro cliente</Button>
      </div>
    </Panel>
  )
}

function NewCustomerForm({ onCreated }: { onCreated: (customer: CustomerBody) => void }) {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const navigate = useNavigate()
  const location = useLocation()
  const [createCustomer] = useCreateCustomerMutation()
  const [formError, setFormError] = useState<string | null>(null)

  async function submit(values: CustomerFormOutput, setError: UseFormSetError<CustomerFormInput>) {
    setFormError(null)
    try {
      onCreated(await createCustomer({ companyId, body: toCreateCustomerRequest(values) }).unwrap())
    } catch (error) {
      if (isUncertainWrite(error)) setFormError(UNCERTAIN)
      else if (isApiError(error) && error.status === 403) setFormError(FORBIDDEN)
      else if (isApiError(error) && error.status === 409) setError('taxId', { type: 'server', message: DUPLICATE }, { shouldFocus: true })
      else if (isApiError(error) && error.status === 503) setFormError(UNAVAILABLE)
      else setFormError(applyServerErrors(error, setError, CUSTOMER_FORM_FIELDS))
    }
  }

  function leave() {
    // Si se llegó desde el listado, se vuelve a él (con sus filtros) aunque haya historial de por medio.
    const from = (location.state as Partial<FromList> | null)?.from
    if (typeof from === 'string' && from.startsWith('/customers')) {
      navigate(from)
      return
    }
    // Sin historial propio (pestaña nueva, enlace directo) se vuelve al inicio.
    const idx = (window.history.state as { idx?: number } | null)?.idx ?? 0
    if (idx > 0) navigate(-1)
    else navigate('/')
  }

  return (
    <CustomerForm mode="create" defaultValues={CUSTOMER_FORM_DEFAULTS} onSubmit={submit} onCancel={leave}
      notice={formError && <Alert variant="error">{formError}</Alert>} />
  )
}
