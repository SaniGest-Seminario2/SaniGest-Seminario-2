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
import { useCreateQuoteMutation } from './api/quotesApi'
import { QUOTE_FORM_FIELDS, toQuoteRequest, type QuoteFormOutput, type QuoteFormValues } from './model/form'
import { quotePath, QUOTES_PATH } from './model/types'
import { QuoteForm } from './QuoteForm'
import { QUOTES_DESCRIPTION, QUOTES_TITLE } from './QuotesListPage'

const FORBIDDEN = 'No tienes permiso para crear cotizaciones en esta empresa.'
const UNCERTAIN = 'No sabemos si se guardó la cotización: la conexión tardó demasiado. Vuelve a intentarlo (no se duplicará) o revisa el listado.'

export function NewQuoteRoute() {
  return <InvoicesGuard need="create"><NewQuotePage /></InvoicesGuard>
}

function NewQuotePage() {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const navigate = useNavigate()
  const { state } = useLocation()
  const listPath = listPathFrom(state, QUOTES_PATH)
  const leave = useLeaveForm(QUOTES_PATH)
  const [createQuote] = useCreateQuoteMutation()
  const idempotency = useIdempotencyKey()
  const [notice, setNotice] = useState<ReactNode>(null)

  async function submit(values: QuoteFormOutput, setError: UseFormSetError<QuoteFormValues>) {
    setNotice(null)
    const body = toQuoteRequest(values)
    try {
      const created = await createQuote({ companyId, body, idempotencyKey: idempotency.keyFor(body) }).unwrap()
      void navigate(quotePath(created.id), { replace: true, state: { from: listPath, ...LEAVE_CONFIRMED, saved: true } })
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
      const message = status === 403 ? FORBIDDEN : applyServerErrors(error, setError, QUOTE_FORM_FIELDS)
      setNotice(message && <Alert variant="error">{message}</Alert>)
    }
  }

  return (
    <>
      <PageHeader title={QUOTES_TITLE} description={QUOTES_DESCRIPTION} />
      <QuoteForm companyId={companyId} onSubmit={submit} onCancel={leave} notice={notice} />
    </>
  )
}
