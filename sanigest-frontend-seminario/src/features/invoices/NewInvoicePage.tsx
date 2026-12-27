import { useState, type ReactNode } from 'react'
import type { UseFormSetError } from 'react-hook-form'
import { useLocation, useNavigate } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { isApiError, isUncertainWrite } from '@/shared/api'
import { applyServerErrors } from '@/shared/forms/applyServerErrors'
import { useIdempotencyKey } from '@/shared/hooks/useIdempotencyKey'
import { useLeaveForm } from '@/shared/hooks/useLeaveForm'
import { listPathFrom } from '@/shared/lib/recordNavigation'
import { LEAVE_CONFIRMED } from '@/shared/lib/unsavedChanges'
import { Alert, Button, LinkButton, PageHeader } from '@/shared/ui'
import { useCreateInvoiceMutation } from './api/invoicesApi'
import { InvoiceForm, type InvoiceSubmit } from './InvoiceForm'
import { InvoicesGuard } from './InvoicesGuard'
import { INVOICES_DESCRIPTION, INVOICES_TITLE } from './InvoicesListPage'
import { toInvoiceRequest } from './model/mappers'
import { INVOICE_FORM_FIELDS, type InvoiceFormValues } from './model/schemas'

const FORBIDDEN = 'No tienes permiso para crear facturas en esta empresa.'
const NOT_AVAILABLE = 'La facturación no está disponible en este momento.'
export const UNCERTAIN = 'No sabemos si se guardó la factura: la conexión tardó demasiado. Vuelve a intentarlo (no se duplicará) o '
  + 'revisa el listado.'

export function NewInvoiceRoute() {
  return <InvoicesGuard need="create"><NewInvoicePage /></InvoicesGuard>
}

function NewInvoicePage() {
  const companyId = useAppSelector(selectActiveCompanyId) as number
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
      // Reemplaza el alta: "atrás" desde la ficha no vuelve a un formulario ya guardado.
      void navigate(`/invoices/${created.id}`, { replace: true, state: { from: listPath, ...LEAVE_CONFIRMED, saved: true } })
    } catch (error) {
      // Sin reintentos automáticos: tras un 504 pudo haberse guardado. El manual usa la misma clave.
      if (isUncertainWrite(error)) {
        setNotice(
          <Alert variant="error">
            <p>{UNCERTAIN}</p>
            <Button onClick={() => void submit(input, setError)}>Reintentar</Button>
            <LinkButton to={listPath}>Revisar el listado</LinkButton>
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
      <PageHeader title={INVOICES_TITLE} description={INVOICES_DESCRIPTION} />
      <InvoiceForm companyId={companyId} onSubmit={submit} onCancel={leave} notice={notice} />
    </>
  )
}
