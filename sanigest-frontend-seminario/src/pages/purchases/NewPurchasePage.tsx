import { useState, type ReactNode } from 'react'
import type { UseFormSetError } from 'react-hook-form'
import { useLocation, useNavigate, useSearchParams } from 'react-router'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { isApiError, isUncertainWrite } from '@/errors/apiError'
import { RecordStatus } from '@/components/common/RecordStatus'
import { applyServerErrors } from '@/errors/applyServerErrors'
import { useIdempotencyKey } from '@/hooks/common/useIdempotencyKey'
import { useLeaveForm } from '@/hooks/common/useLeaveForm'
import { translator } from '@/shared/i18n'
import { listPathFrom } from '@/shared/lib/recordNavigation'
import { LEAVE_CONFIRMED } from '@/shared/lib/unsavedChanges'
import { Alert, Button, LinkButton, PageHeader } from '@/components/ui'
import { useCreatePurchaseMutation } from '@/apis/purchases/purchasesApi'
import { toPurchaseRequest } from '@/services/purchases/purchaseMappers'
import { usePurchasesAccess } from '@/hooks/access/purchasesAccess'
import { PURCHASE_FORM_FIELDS, type PurchaseFormValues } from '@/schemas/purchases'
import { PurchaseForm, type PurchaseSubmit } from '@/components/purchases/PurchaseForm'
import { PurchasesGuard } from '@/components/purchases/PurchasesGuard'
import { UNCERTAIN, PURCHASES_TITLE } from '@/constants/purchases'
import { useGetReceivedInvoiceQuery } from '@/apis/purchases/receivedInvoicesApi'
import { receivedPath, type ReceivedInvoice } from '@/types/receivedInvoices'

const t = translator('purchases')
const common = translator('common')

const FORBIDDEN = t('forbidden')
const NOT_AVAILABLE = t('unavailable')

export function NewPurchaseRoute() {
  const [params] = useSearchParams()
  const receivedId = params.get('received')
  return (
    <PurchasesGuard need="create">
      {receivedId ? <FromReceived key={receivedId} id={receivedId} /> : <NewPurchasePage arrivingAt={params.get('warehouse') ?? undefined} />}
    </PurchasesGuard>
  )
}

/** Creation from a received invoice (`?received=`): it waits to have it so as to fill in the form. */
function FromReceived({ id }: { id: string }) {
  const companyId = useActiveCompanyId() as number
  const { data, error, isFetching, refetch } = useGetReceivedInvoiceQuery({ companyId, id }, { refetchOnMountOrArgChange: true })
  // It is set on opening: when the purchase is registered it is read again and would no longer be "sin registrar".
  const [invoice, setInvoice] = useState<ReceivedInvoice | null>(null)
  if (!invoice && data && !isFetching && data.supplierId !== null && data.purchase === null && data.status !== 'REJECTED') setInvoice(data)
  if (invoice) return <NewPurchasePage received={invoice} />
  return (
    <>
      <PageHeader nested title={PURCHASES_TITLE} />
      {data && !error && !isFetching
        ? (
          <Alert variant="info">
            <p>{data.purchase ? t('receivedAlready', { number: data.purchase.number })
              : data.status === 'REJECTED' ? t('receivedRejected') : t('supplierFirst')}</p>
            <LinkButton to={receivedPath(id)}>{t('seeInvoice')}</LinkButton>
          </Alert>
        )
        : <RecordStatus error={isFetching ? undefined : error} listPath="/purchases/received" onRetry={() => void refetch()}
            notFoundText={t('invoiceNotFound')} />}
    </>
  )
}

function NewPurchasePage({ received, arrivingAt }: { received?: ReceivedInvoice; arrivingAt?: string }) {
  const companyId = useActiveCompanyId() as number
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
      // Replaces the creation: "back" from the record does not return to an already saved form.
      void navigate(`/purchases/${created.id}`, { replace: true, state: { from: listPath, ...LEAVE_CONFIRMED, saved: true } })
    } catch (error) {
      // Without automatic retries: after a 504 it may have been saved.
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
          : applyServerErrors(error, setError, PURCHASE_FORM_FIELDS)
      setNotice(message && <Alert variant="error">{message}</Alert>)
    }
  }

  return (
    <>
      <PageHeader nested title={PURCHASES_TITLE} />
      <PurchaseForm companyId={companyId} onSubmit={submit} onCancel={leave} received={received} arrivingAt={arrivingAt} notice={notice} allowedTypes={creatableTypes} />
    </>
  )
}
