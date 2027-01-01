import { useState } from 'react'
import type { UseFormSetError } from 'react-hook-form'
import { useNavigate } from 'react-router'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { isApiError, isUncertainWrite } from '@/errors/apiError'
import { applyServerErrors } from '@/errors/applyServerErrors'
import { useLeaveForm } from '@/hooks/common/useLeaveForm'
import { translator } from '@/shared/i18n'
import { formatTaxId } from '@/shared/lib/dominicanTaxId'
import { Alert, Button, DetailList, formStyles as styles, LinkButton, PageHeader, Panel } from '@/components/ui'
import { useCreateCustomerMutation } from '@/apis/customers/customersApi'
import { CustomerForm } from '@/components/customers/CustomerForm'
import { useCustomersAccess } from '@/hooks/access/customersAccess'
import { toCreateCustomerRequest } from '@/services/customers/customerMappers'
import { CUSTOMER_FORM_DEFAULTS, CUSTOMER_FORM_FIELDS, type CustomerFormInput, type CustomerFormOutput } from '@/schemas/customers'
import {
  CATEGORY_LABELS, CUSTOMER_STATUS_LABELS, CUSTOMER_TYPE_LABELS, FISCAL_RECEIPT_LABELS, PAYMENT_TERM_LABELS,
  type CustomerBody,
} from '@/types/customers'

const t = translator('customers')
const common = translator('common')
const doc = translator('documents')

const FORBIDDEN = t('createForbidden')
const DUPLICATE = t('duplicate')
const UNAVAILABLE = t('unavailable')
const UNCERTAIN = t('uncertain')

export function NewCustomerPage() {
  const [created, setCreated] = useState<CustomerBody | null>(null)
  // The `key` remounts the empty form when another customer is recorded.
  const [formKey, setFormKey] = useState(0)
  return (
    <>
      <PageHeader nested title={t('title')} />
      {created
        ? <CreatedCustomer customer={created} onAnother={() => { setCreated(null); setFormKey((key) => key + 1) }} />
        : <NewCustomerForm key={formKey} onCreated={setCreated} />}
    </>
  )
}

function CreatedCustomer({ customer, onAnother }: { customer: CustomerBody; onAnother: () => void }) {
  const navigate = useNavigate()
  const { canRead } = useCustomersAccess()
  return (
    <Panel as="article" className={styles.panel}>
      <Alert variant="success">{t('created')}</Alert>
      <DetailList items={[
        { label: t('customerType'), value: CUSTOMER_TYPE_LABELS[customer.customerType] },
        { label: customer.customerType === 'LEGAL_ENTITY' ? t('companyName') : t('fullName'), value: customer.fullName },
        { label: t('document'), value: customer.taxId ? formatTaxId(customer.taxId) : null },
        { label: t('usualReceipt'), value: FISCAL_RECEIPT_LABELS[customer.fiscalReceiptType] },
        { label: doc('paymentCondition'), value: PAYMENT_TERM_LABELS[customer.paymentTerm] },
        { label: common('category'), value: CATEGORY_LABELS[customer.category] },
        { label: doc('status'), value: CUSTOMER_STATUS_LABELS[customer.status] },
        { label: t('mainPhone'), value: customer.primaryPhone },
        { label: common('email'), value: customer.email },
      ]} />
      <div className={styles.actions}>
        <Button variant="secondary" onClick={() => navigate('/')}>{common('goHome')}</Button>
        {canRead && <LinkButton to="/customers">{t('viewCustomers')}</LinkButton>}
        <Button onClick={onAnother}>{t('addAnother')}</Button>
      </div>
    </Panel>
  )
}

function NewCustomerForm({ onCreated }: { onCreated: (customer: CustomerBody) => void }) {
  const companyId = useActiveCompanyId() as number
  const leave = useLeaveForm('/customers')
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

  return (
    <CustomerForm mode="create" defaultValues={CUSTOMER_FORM_DEFAULTS} onSubmit={submit} onCancel={leave}
      notice={formError && <Alert variant="error">{formError}</Alert>} />
  )
}
