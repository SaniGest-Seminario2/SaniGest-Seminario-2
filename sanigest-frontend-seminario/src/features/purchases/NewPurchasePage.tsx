import { useRef, useState, type ReactNode } from 'react'
import type { UseFormSetError } from 'react-hook-form'
import { useLocation, useNavigate } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { isApiError, isUncertainWrite } from '@/shared/api'
import { applyServerErrors } from '@/shared/forms/applyServerErrors'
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

const FORBIDDEN = 'No tienes permiso para registrar compras ni gastos en esta empresa.'
const NOT_AVAILABLE = 'El registro de compras y gastos aún no está disponible.'
export const UNCERTAIN = 'No sabemos si se guardó la operación: el servidor no respondió a tiempo. Revisa el listado antes de '
  + 'intentarlo otra vez.'

export function NewPurchaseRoute() {
  return <PurchasesGuard need="create"><NewPurchasePage /></PurchasesGuard>
}

function NewPurchasePage() {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const navigate = useNavigate()
  const { state } = useLocation()
  const listPath = listPathFrom(state, '/purchases')
  const leave = useLeaveForm('/purchases')
  const [createPurchase] = useCreatePurchaseMutation()
  const { creatableTypes } = usePurchasesAccess()
  // Una clave por formulario: el doble envío o un reintento tras un 504 no duplican la operación. Solo se renueva si,
  // tras un 400, el usuario envía datos distintos (el servidor devolvería el registro de la clave anterior).
  const key = useRef<{ value: string; body: string; renewOnChange: boolean }>({ value: crypto.randomUUID(), body: '', renewOnChange: false })
  const [notice, setNotice] = useState<ReactNode>(null)

  async function submit(input: PurchaseSubmit, setError: UseFormSetError<PurchaseFormValues>) {
    setNotice(null)
    const body = toPurchaseRequest(input.values, input.status)
    const serialized = JSON.stringify(body)
    if (key.current.renewOnChange && serialized !== key.current.body) key.current.value = crypto.randomUUID()
    key.current.body = serialized
    key.current.renewOnChange = false
    try {
      const created = await createPurchase({ companyId, body, idempotencyKey: key.current.value }).unwrap()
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
      if (statusCode === 400) key.current.renewOnChange = true
      const message = statusCode === 403 ? FORBIDDEN
        : statusCode === 404 ? NOT_AVAILABLE
          : applyServerErrors(error, setError, PURCHASE_FORM_FIELDS)
      setNotice(message && <Alert variant="error">{message}</Alert>)
    }
  }

  return (
    <>
      <PageHeader title={PURCHASES_TITLE} description={PURCHASES_DESCRIPTION} />
      <PurchaseForm companyId={companyId} onSubmit={submit} onCancel={leave} notice={notice} allowedTypes={creatableTypes} />
    </>
  )
}
