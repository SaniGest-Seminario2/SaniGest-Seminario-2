import { useLocation, useParams } from 'react-router'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { InvoicesGuard } from '@/components/invoices/InvoicesGuard'
import { RecordNotFound, RecordStatus } from '@/components/common/RecordStatus'
import { RecordNotice } from '@/components/common/RecordNotice'
import { useRecordEditor } from '@/hooks/common/useRecordEditor'
import { listPathFrom } from '@/shared/lib/recordNavigation'
import { PageHeader } from '@/components/ui'
import { useGetRecurringInvoiceQuery, useLazyGetRecurringInvoiceQuery, useUpdateRecurringInvoiceMutation } from '@/apis/recurring-invoices/recurringInvoicesApi'
import { RECURRING_FORM_FIELDS, toRecurringRequest, type RecurringFormOutput, type RecurringFormValues } from '@/services/recurring-invoices/recurringInvoiceForm'
import { recurringPath, RECURRING_PATH } from '@/services/invoices/paths'
import type { RecurringDetail } from '@/types/recurringInvoices'
import { RecurringForm } from '@/components/recurring-invoices/RecurringForm'
import { RECURRING_NOT_FOUND, RECURRING_TITLE } from '@/constants/recurringInvoices'

export function EditRecurringRoute() {
  const { recurringId = '' } = useParams()
  return <InvoicesGuard need="update"><EditRecurringPage key={recurringId} id={recurringId} /></InvoicesGuard>
}

function EditRecurringPage({ id }: { id: string }) {
  const companyId = useActiveCompanyId() as number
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
        onSubmit={(values, setError) => editor.submit(values, setError)} onCancel={editor.cancel} notice={editor.notice && <RecordNotice notice={editor.notice} />} />
    )
  } else {
    content = (
      <RecordStatus error={query.isFetching ? undefined : query.error} notFoundText={RECURRING_NOT_FOUND} listPath={listPath}
        onRetry={() => void query.refetch()} />
    )
  }
  return (
    <>
      <PageHeader nested title={RECURRING_TITLE} />
      {content}
    </>
  )
}
