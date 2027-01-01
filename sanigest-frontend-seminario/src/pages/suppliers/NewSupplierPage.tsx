import { useState } from 'react'
import type { UseFormSetError } from 'react-hook-form'
import { useLocation, useNavigate } from 'react-router'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { isApiError, isUncertainWrite } from '@/errors/apiError'
import { applyServerErrors } from '@/errors/applyServerErrors'
import { useLeaveForm } from '@/hooks/common/useLeaveForm'
import { translator } from '@/shared/i18n'
import { formatTaxId } from '@/shared/lib/dominicanTaxId'
import { Alert, Button, DetailList, formStyles as styles, LinkButton, PageHeader, Panel } from '@/components/ui'
import { useCreateSupplierMutation } from '@/apis/suppliers/suppliersApi'
import { toCreateSupplierRequest } from '@/services/suppliers/supplierMappers'
import { SUPPLIER_FORM_DEFAULTS, SUPPLIER_FORM_FIELDS, type SupplierFormInput, type SupplierFormOutput } from '@/schemas/suppliers'
import { useSuppliersAccess } from '@/hooks/access/suppliersAccess'
import {
  creditTermLabel, SUPPLIER_CATEGORY_LABELS, SUPPLIER_PAYMENT_TERM_LABELS, SUPPLIER_STATUS_LABELS, SUPPLY_TYPE_LABELS,
  type SupplierBody,
} from '@/types/suppliers'
import { SupplierForm } from '@/components/suppliers/SupplierForm'
import { SuppliersGuard } from '@/components/suppliers/SuppliersGuard'

const t = translator('suppliers')
const common = translator('common')
const doc = translator('documents')

const FORBIDDEN = t('createForbidden')
const DUPLICATE = t('duplicate')
const NOT_AVAILABLE = t('createUnavailable')
const UNAVAILABLE = t('unavailable')
const UNCERTAIN = t('uncertain')

/** Behind VITE_FEATURE_SUPPLIERS: with the flag off it answers "Página no encontrada". */
export function SuppliersRoute() {
  return <SuppliersGuard need="create"><NewSupplierPage /></SuppliersGuard>
}

/** What one arrives with from a received invoice: the issuer's data and where to return to. */
type FromInvoice = { supplier?: { name: string; taxId: string }; returnTo?: string }
const useFromInvoice = () => (useLocation().state as FromInvoice | null) ?? {}

/** `#editor-proveedor` of the mockup (pages/proveedores.html), without the supplies or the editable categories. */
export function NewSupplierPage() {
  const [created, setCreated] = useState<SupplierBody | null>(null)
  // The `key` remounts the empty form when another supplier is registered.
  const [formKey, setFormKey] = useState(0)
  return (
    <>
      <PageHeader nested title={t('title')} />
      {created
        ? <CreatedSupplier supplier={created} onAnother={() => { setCreated(null); setFormKey((key) => key + 1) }} />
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
      <Alert variant="success">{t('created')}</Alert>
      <DetailList items={[
        { label: t('name'), value: supplier.name },
        { label: t('taxId'), value: supplier.taxId ? formatTaxId(supplier.taxId) : null },
        { label: t('contactPerson'), value: supplier.contactName },
        { label: common('phone'), value: supplier.phone },
        { label: common('email'), value: supplier.email },
        { label: t('supplyType'), value: supplier.supplyType ? SUPPLY_TYPE_LABELS[supplier.supplyType] : null },
        { label: t('mainCategory'), value: supplier.category ? SUPPLIER_CATEGORY_LABELS[supplier.category] : null },
        { label: doc('paymentCondition'), value: supplier.paymentTerm ? SUPPLIER_PAYMENT_TERM_LABELS[supplier.paymentTerm] : null },
        { label: t('creditTerm'), value: supplier.creditTermDays ? creditTermLabel(supplier.creditTermDays) : null },
        { label: doc('status'), value: supplier.status ? SUPPLIER_STATUS_LABELS[supplier.status] : null },
      ]} />
      <div className={styles.actions}>
        <Button variant="secondary" onClick={() => navigate('/')}>{common('goHome')}</Button>
        {canRead && <LinkButton to="/suppliers">{t('viewSuppliers')}</LinkButton>}
        {returnTo
          ? <LinkButton variant="primary" to={returnTo}>{t('backToInvoice')}</LinkButton>
          : <Button onClick={onAnother}>{t('addAnother')}</Button>}
      </div>
    </Panel>
  )
}

function NewSupplierForm({ onCreated }: { onCreated: (supplier: SupplierBody) => void }) {
  const companyId = useActiveCompanyId() as number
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
