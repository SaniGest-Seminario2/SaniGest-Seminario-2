import { useLocation, useParams } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { InvoicesGuard } from '@/features/invoices/InvoicesGuard'
import { RecordNotFound, RecordStatus } from '@/shared/components/RecordStatus'
import { useRecordEditor } from '@/shared/hooks/useRecordEditor'
import { listPathFrom } from '@/shared/lib/recordNavigation'
import { PageHeader } from '@/shared/ui'
import { useGetRecurringInvoiceQuery, useLazyGetRecurringInvoiceQuery, useUpdateRecurringInvoiceMutation } from './api/recurringInvoicesApi'
import { RECURRING_FORM_FIELDS, toRecurringRequest, type RecurringFormOutput, type RecurringFormValues } from './model/form'
import { recurringPath, RECURRING_PATH, type RecurringDetail } from './model/types'
import { RecurringForm } from './RecurringForm'
import { RECURRING_DESCRIPTION, RECURRING_TITLE } from './RecurringListPage'

export const RECURRING_NOT_FOUND = 'Esta factura recurrente no existe o ya no está disponible.'

export function EditRecurringRoute() {
  const { recurringId = '' } = useParams()
  return <InvoicesGuard need="update"><EditRecurringPage key={recurringId} id={recurringId} /></InvoicesGuard>
}

function EditRecurringPage({ id }: { id: string }) {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { state } = useLocation()
  const listPath = listPathFrom(state, RECURRING_PATH)
  const detailPath = recurringPath(id)
  const query = useGetRecurringInvoiceQuery({ companyId, id }, { refetchOnMountOrArgChange: true })
  const [fetchRecurring] = useLazyGetRecurringInvoiceQuery()
  const [updateRecurring] = useUpdateRecurringInvoiceMutation()
  const editor = useRecordEditor<RecurringDetail, RecurringFormValues, RecurringFormOutput>({
    query,
    fields: RECURRING_FORM_FIELDS,
    save: (values, version) => updateRecurring({ companyId, id, body: { ...toRecurringRequest(values), version } }).unwrap(),
    reload: () => fetchRecurring({ companyId, id }).unwrap(),
    detailPath,
    from: { from: listPath },
  })

  let content
  if (editor.isGone) {
    content = <RecordNotFound text={RECURRING_NOT_FOUND} listPath={listPath} />
  } else if (editor.record) {
    content = (
      <RecurringForm key={editor.record.version} companyId={companyId} recurring={editor.record}
        onSubmit={(values, setError) => editor.submit(values, setError)} onCancel={editor.cancel} notice={editor.notice} />
    )
  } else {
    content = (
      <RecordStatus error={query.isFetching ? undefined : query.error} notFoundText={RECURRING_NOT_FOUND} listPath={listPath}
        onRetry={() => void query.refetch()} />
    )
  }
  return (
    <>
      <PageHeader title={RECURRING_TITLE} description={RECURRING_DESCRIPTION} />
      {content}
    </>
  )
}
