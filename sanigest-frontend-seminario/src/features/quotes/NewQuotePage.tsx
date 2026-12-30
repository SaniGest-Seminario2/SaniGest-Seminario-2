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
import { translator } from '@/shared/i18n'
import { listPathFrom } from '@/shared/lib/recordNavigation'
import { LEAVE_CONFIRMED } from '@/shared/lib/unsavedChanges'
import { Alert, Button, LinkButton, PageHeader } from '@/shared/ui'
import { useCreateQuoteMutation } from './api/quotesApi'
import { QUOTE_FORM_FIELDS, toQuoteRequest, type QuoteFormOutput, type QuoteFormValues } from './model/form'
import { quotePath, QUOTES_PATH } from './model/types'
import { QuoteForm } from './QuoteForm'
import { QUOTES_TITLE } from './model/texts'

const t = translator('quotes')
const common = translator('common')

const FORBIDDEN = t('forbidden')
const UNCERTAIN = t('uncertain')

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
            <Button onClick={() => void submit(values, setError)}>{common('retry')}</Button>
            <LinkButton to={listPath}>{common('checkList')}</LinkButton>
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
      <PageHeader nested title={QUOTES_TITLE} />
      <QuoteForm companyId={companyId} onSubmit={submit} onCancel={leave} notice={notice} />
    </>
  )
}
