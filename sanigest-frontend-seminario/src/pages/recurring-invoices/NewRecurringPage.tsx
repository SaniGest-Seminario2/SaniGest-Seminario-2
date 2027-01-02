import { useState, type ReactNode } from 'react'
import type { UseFormSetError } from 'react-hook-form'
import { useLocation, useNavigate } from 'react-router'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { InvoicesGuard } from '@/components/invoices/InvoicesGuard'
import { isApiError, isUncertainWrite } from '@/errors/apiError'
import { applyServerErrors } from '@/errors/applyServerErrors'
import { useIdempotencyKey } from '@/hooks/common/useIdempotencyKey'
import { useLeaveForm } from '@/hooks/common/useLeaveForm'
import { translator } from '@/shared/i18n'
import { listPathFrom } from '@/shared/lib/recordNavigation'
import { LEAVE_CONFIRMED } from '@/shared/lib/unsavedChanges'
import { Alert, Button, LinkButton, PageHeader } from '@/components/ui'
import { useCreateRecurringInvoiceMutation } from '@/apis/recurring-invoices/recurringInvoicesApi'
import { RECURRING_FORM_FIELDS, toRecurringRequest, type RecurringFormOutput, type RecurringFormValues } from '@/services/recurring-invoices/recurringInvoiceForm'
import { recurringPath, RECURRING_PATH } from '@/services/invoices/paths'
import { RecurringForm } from '@/components/recurring-invoices/RecurringForm'
import { RECURRING_TITLE } from '@/constants/recurringInvoices'

const t = translator('recurring')
const common = translator('common')

const FORBIDDEN = t('forbidden')
const UNCERTAIN = t('uncertain')

export function NewRecurringRoute() {
  return <InvoicesGuard need="create"><NewRecurringPage /></InvoicesGuard>
}

function NewRecurringPage() {
  const companyId = useActiveCompanyId() as number
  const navigate = useNavigate()
  const { state } = useLocation()
  const listPath = listPathFrom(state, RECURRING_PATH)
  const leave = useLeaveForm(RECURRING_PATH)
  const [createRecurring] = useCreateRecurringInvoiceMutation()
  const idempotency = useIdempotencyKey()
  const [notice, setNotice] = useState<ReactNode>(null)

  async function submit(values: RecurringFormOutput, setError: UseFormSetError<RecurringFormValues>) {
    setNotice(null)
    const body = toRecurringRequest(values)
    try {
      const created = await createRecurring({ companyId, body, idempotencyKey: idempotency.keyFor(body) }).unwrap()
      void navigate(recurringPath(created.id), { replace: true, state: { from: listPath, ...LEAVE_CONFIRMED, saved: true } })
    } catch (error) {
      if (isUncertainWrite(error)) {
        setNotice(
          <Alert variant="error">
            <p>{UNCERTAIN}</p>
            <Button onClick={() => void submit(values, setError)}>{common('retry')}</Button>
            <LinkButton to={listPath}>{common('checkList')}</LinkButton>
          </Alert>,
        )
        return
      }
      const status = isApiError(error) ? error.status : null
      if (status === 400) idempotency.rejected()
      const message = status === 403 ? FORBIDDEN : applyServerErrors(error, setError, RECURRING_FORM_FIELDS)
      setNotice(message && <Alert variant="error">{message}</Alert>)
    }
  }

  return (
    <>
      <PageHeader nested title={RECURRING_TITLE} />
      <RecurringForm companyId={companyId} onSubmit={submit} onCancel={leave} notice={notice} />
    </>
  )
}
