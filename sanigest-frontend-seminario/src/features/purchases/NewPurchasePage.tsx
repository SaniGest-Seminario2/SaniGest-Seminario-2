import { useState, type ReactNode } from 'react'
import type { UseFormSetError } from 'react-hook-form'
import { useLocation, useNavigate, useSearchParams } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { isApiError, isUncertainWrite } from '@/shared/api'
import { RecordStatus } from '@/shared/components/RecordStatus'
import { applyServerErrors } from '@/shared/forms/applyServerErrors'
import { useIdempotencyKey } from '@/shared/hooks/useIdempotencyKey'
import { useLeaveForm } from '@/shared/hooks/useLeaveForm'
import { listPathFrom } from '@/shared/lib/recordNavigation'
import { LEAVE_CONFIRMED } from '@/shared/lib/unsavedChanges'
import { Alert, Button, LinkButton, PageHeader } from '@/shared/ui'
import { useCreatePurchaseMutation } from './api/purchasesApi'
import { toPurchaseRequest } from './model/mappers'
import { usePurchasesAccess } from './model/purchasesAccess'
import { PURCHASE_FORM_FIELDS, type PurchaseFormValues } from './model/schemas'
import { PurchaseForm, type PurchaseSubmit } from './PurchaseForm'
import { PurchasesGuard } from './PurchasesGuard'
import { PURCHASES_DESCRIPTION, PURCHASES_TITLE } from './PurchasesListPage'
import { useGetReceivedInvoiceQuery } from './received/receivedInvoicesApi'
import { receivedPath, type ReceivedInvoice } from './received/types'

const FORBIDDEN = 'No tienes permiso para registrar compras ni gastos en esta empresa.'
const NOT_AVAILABLE = 'El registro de compras y gastos no está disponible en este momento.'
export const UNCERTAIN = 'No sabemos si se guardó la operación: la conexión tardó demasiado. Revisa el listado antes de '
  + 'intentarlo otra vez.'

export function NewPurchaseRoute() {
  const receivedId = useSearchParams()[0].get('received')
  return (
    <PurchasesGuard need="create">
      {receivedId ? <FromReceived key={receivedId} id={receivedId} /> : <NewPurchasePage />}
    </PurchasesGuard>
  )
}

/** Alta a partir de una factura recibida (`?received=`): espera a tenerla para rellenar el formulario. */
function FromReceived({ id }: { id: string }) {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { data, error, isFetching, refetch } = useGetReceivedInvoiceQuery({ companyId, id }, { refetchOnMountOrArgChange: true })
  // Se fija al abrir: al registrar la compra se vuelve a leer y ya no estaría "sin registrar".
  const [invoice, setInvoice] = useState<ReceivedInvoice | null>(null)
  if (!invoice && data && !isFetching && data.supplierId !== null && data.purchase === null && data.status !== 'REJECTED') setInvoice(data)
  if (invoice) return <NewPurchasePage received={invoice} />
  return (
    <>
      <PageHeader title={PURCHASES_TITLE} description={PURCHASES_DESCRIPTION} />
      {data && !error && !isFetching
        ? (
          <Alert variant="info">
            <p>{data.purchase ? `Esta factura ya está registrada como ${data.purchase.number}.`
              : data.status === 'REJECTED' ? 'Esta factura fue rechazada: no se puede registrar.' : 'Registra primero al proveedor.'}</p>
            <LinkButton to={receivedPath(id)}>Ver la factura</LinkButton>
          </Alert>
        )
        : <RecordStatus error={isFetching ? undefined : error} listPath="/purchases/received" onRetry={() => void refetch()}
            notFoundText="Esta factura no existe o ya no está disponible." />}
    </>
  )
}

function NewPurchasePage({ received }: { received?: ReceivedInvoice }) {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const navigate = useNavigate()
  const { state } = useLocation()
  const listPath = listPathFrom(state, '/purchases')
  const leave = useLeaveForm(received ? receivedPath(received.id) : '/purchases')
  const [createPurchase] = useCreatePurchaseMutation()
  const { creatableTypes } = usePurchasesAccess()
  const idempotency = useIdempotencyKey()
  const [notice, setNotice] = useState<ReactNode>(null)

  async function submit(input: PurchaseSubmit, setError: UseFormSetError<PurchaseFormValues>) {
    setNotice(null)
    const body = toPurchaseRequest(input.values, input.status)
    try {
      const created = await createPurchase({ companyId, body, idempotencyKey: idempotency.keyFor(body) }).unwrap()
      // Reemplaza el alta: "atrás" desde la ficha no vuelve a un formulario ya guardado.
      void navigate(`/purchases/${created.id}`, { replace: true, state: { from: listPath, ...LEAVE_CONFIRMED, saved: true } })
    } catch (error) {
      // Sin reintentos automáticos: tras un 504 pudo haberse guardado.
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
          : applyServerErrors(error, setError, PURCHASE_FORM_FIELDS)
      setNotice(message && <Alert variant="error">{message}</Alert>)
    }
  }

  return (
    <>
      <PageHeader title={PURCHASES_TITLE} description={PURCHASES_DESCRIPTION} />
      <PurchaseForm companyId={companyId} onSubmit={submit} onCancel={leave} received={received} notice={notice} allowedTypes={creatableTypes} />
    </>
  )
}
