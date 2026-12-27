import { useState, type ReactNode } from 'react'
import type { UseFormSetError } from 'react-hook-form'
import { useLocation, useNavigate } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { InvoicesGuard } from '@/features/invoices/InvoicesGuard'
import { isApiError, isUncertainWrite } from '@/shared/api'
import { applyServerErrors } from '@/shared/forms/applyServerErrors'
import { useIdempotencyKey } from '@/shared/hooks/useIdempotencyKey'
import { useLeaveForm } from '@/shared/hooks/useLeaveForm'
import { listPathFrom } from '@/shared/lib/recordNavigation'
import { LEAVE_CONFIRMED } from '@/shared/lib/unsavedChanges'
import { Alert, Button, LinkButton, PageHeader } from '@/shared/ui'
import { useCreateRecurringInvoiceMutation } from './api/recurringInvoicesApi'
import { RECURRING_FORM_FIELDS, toRecurringRequest, type RecurringFormOutput, type RecurringFormValues } from './model/form'
import { recurringPath, RECURRING_PATH } from './model/types'
import { RecurringForm } from './RecurringForm'
import { RECURRING_DESCRIPTION, RECURRING_TITLE } from './RecurringListPage'

const FORBIDDEN = 'No tienes permiso para crear facturas recurrentes en esta empresa.'
const UNCERTAIN = 'No sabemos si se guardó: la conexión tardó demasiado. Vuelve a intentarlo (no se duplicará) o revisa el listado.'

export function NewRecurringRoute() {
  return <InvoicesGuard need="create"><NewRecurringPage /></InvoicesGuard>
}

function NewRecurringPage() {
  const companyId = useAppSelector(selectActiveCompanyId) as number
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
            <Button onClick={() => void submit(values, setError)}>Reintentar</Button>
            <LinkButton to={listPath}>Revisar el listado</LinkButton>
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
      <PageHeader title={RECURRING_TITLE} description={RECURRING_DESCRIPTION} />
      <RecurringForm companyId={companyId} onSubmit={submit} onCancel={leave} notice={notice} />
    </>
  )
}
