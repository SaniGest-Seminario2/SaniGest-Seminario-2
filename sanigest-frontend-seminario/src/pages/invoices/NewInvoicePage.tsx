import { useState, type ReactNode } from 'react'
import type { UseFormSetError } from 'react-hook-form'
import { useLocation, useNavigate } from 'react-router'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { isApiError, isUncertainWrite } from '@/errors/apiError'
import { applyServerErrors } from '@/errors/applyServerErrors'
import { useIdempotencyKey } from '@/hooks/common/useIdempotencyKey'
import { useLeaveForm } from '@/hooks/common/useLeaveForm'
import { translator } from '@/shared/i18n'
import { listPathFrom } from '@/shared/lib/recordNavigation'
import { LEAVE_CONFIRMED } from '@/shared/lib/unsavedChanges'
import { Alert, Button, LinkButton, PageHeader } from '@/components/ui'
import { useCreateInvoiceMutation } from '@/apis/invoices/invoicesApi'
import { InvoiceForm, type InvoiceSubmit } from '@/components/invoices/InvoiceForm'
import { InvoicesGuard } from '@/components/invoices/InvoicesGuard'
import { UNCERTAIN, INVOICES_TITLE } from '@/constants/invoices'
import { toInvoiceRequest } from '@/services/invoices/invoiceMappers'
import { INVOICE_FORM_FIELDS, type InvoiceFormValues } from '@/schemas/invoices'

const t = translator('invoices')
const common = translator('common')

const FORBIDDEN = t('forbidden')
const NOT_AVAILABLE = t('unavailable')

export function NewInvoiceRoute() {
  return <InvoicesGuard need="create"><NewInvoicePage /></InvoicesGuard>
}

function NewInvoicePage() {
  const companyId = useActiveCompanyId() as number
  const navigate = useNavigate()
  const { state } = useLocation()
  const listPath = listPathFrom(state, '/invoices')
  const leave = useLeaveForm('/invoices')
  const [createInvoice] = useCreateInvoiceMutation()
  const idempotency = useIdempotencyKey()
  const [notice, setNotice] = useState<ReactNode>(null)

  async function submit(input: InvoiceSubmit, setError: UseFormSetError<InvoiceFormValues>) {
    setNotice(null)
    const body = toInvoiceRequest(input.values, input.status)
    try {
      const created = await createInvoice({ companyId, body, idempotencyKey: idempotency.keyFor(body) }).unwrap()
      // Replaces the creation: "back" from the record does not return to an already saved form.
      void navigate(`/invoices/${created.id}`, { replace: true, state: { from: listPath, ...LEAVE_CONFIRMED, saved: true } })
    } catch (error) {
      // Without automatic retries: after a 504 it may have been saved. The manual one uses the same key.
      if (isUncertainWrite(error)) {
        setNotice(
          <Alert variant="error">
            <p>{UNCERTAIN}</p>
            <Button onClick={() => void submit(input, setError)}>{common('retry')}</Button>
            <LinkButton to={listPath}>{common('checkList')}</LinkButton>
          </Alert>,
        )
        return
      }
      const statusCode = isApiError(error) ? error.status : null
      if (statusCode === 400) idempotency.rejected()
      const message = statusCode === 403 ? FORBIDDEN
        : statusCode === 404 ? NOT_AVAILABLE
          : applyServerErrors(error, setError, INVOICE_FORM_FIELDS)
      setNotice(message && <Alert variant="error">{message}</Alert>)
    }
  }

  return (
    <>
      <PageHeader nested title={INVOICES_TITLE} />
      <InvoiceForm companyId={companyId} onSubmit={submit} onCancel={leave} notice={notice} />
    </>
  )
}
