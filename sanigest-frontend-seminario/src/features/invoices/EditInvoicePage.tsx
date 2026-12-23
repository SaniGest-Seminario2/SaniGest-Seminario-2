import { useLocation, useParams } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { RecordNotFound, RecordStatus } from '@/shared/components/RecordStatus'
import { useRecordEditor } from '@/shared/hooks/useRecordEditor'
import { listPathFrom } from '@/shared/lib/recordNavigation'
import { Alert, LinkButton, PageHeader, Panel } from '@/shared/ui'
import { useGetInvoiceQuery, useLazyGetInvoiceQuery, useUpdateInvoiceMutation } from './api/invoicesApi'
import { InvoiceForm, type InvoiceSubmit } from './InvoiceForm'
import { InvoicesGuard } from './InvoicesGuard'
import { INVOICES_DESCRIPTION, INVOICES_TITLE } from './InvoicesListPage'
import { toInvoiceRequest } from './model/mappers'
import { INVOICE_FORM_FIELDS, type InvoiceFormValues } from './model/schemas'
import type { InvoiceDetail } from './model/types'
import { UNCERTAIN } from './NewInvoicePage'

const NOT_FOUND = 'Esta factura no existe o ya no está disponible.'
export const ALREADY_ISSUED = 'Esta factura ya fue emitida y no puede editarse.'

export function EditInvoiceRoute() {
  const { invoiceId = '' } = useParams()
  return <InvoicesGuard need="update"><EditInvoicePage key={invoiceId} id={invoiceId} /></InvoicesGuard>
}

/** Solo borradores: una factura emitida es inmutable (el servidor responde 409). */
function EditInvoicePage({ id }: { id: string }) {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { state } = useLocation()
  const listPath = listPathFrom(state, '/invoices')
  const detailPath = `/invoices/${id}`
  const query = useGetInvoiceQuery({ companyId, id }, { refetchOnMountOrArgChange: true })
  const [fetchInvoice] = useLazyGetInvoiceQuery()
  const [updateInvoice] = useUpdateInvoiceMutation()
  const issued = (
    <Alert variant="error">
      <p>{ALREADY_ISSUED}</p>
      <LinkButton to={detailPath} state={{ from: listPath }}>Ver detalle</LinkButton>
    </Alert>
  )
  const editor = useRecordEditor<InvoiceDetail, InvoiceFormValues, InvoiceSubmit>({
    query,
    fields: INVOICE_FORM_FIELDS,
    save: ({ values, status }, version) =>
      updateInvoice({ companyId, id, body: { ...toInvoiceRequest(values, status), version } }).unwrap(),
    reload: () => fetchInvoice({ companyId, id }).unwrap(),
    // Otro usuario la emitió mientras se editaba.
    explainConflict: (current) => (current.status === 'ISSUED' ? issued : null),
    uncertainNotice: (
      <Alert variant="error">
        <p>{UNCERTAIN}</p>
        <LinkButton to={listPath}>Revisar el listado</LinkButton>
      </Alert>
    ),
    detailPath,
    from: { from: listPath },
  })

  let content
  if (editor.isGone) {
    content = <RecordNotFound text={NOT_FOUND} listPath={listPath} />
  } else if (editor.record?.status === 'ISSUED') {
    content = <Panel as="article">{issued}</Panel>
  } else if (editor.record) {
    // La `key` remonta el formulario al cargar otra versión.
    content = (
      <InvoiceForm key={editor.record.version} companyId={companyId} draft={editor.record}
        onSubmit={(submit, setError) => editor.submit(submit, setError)} onCancel={editor.cancel} notice={editor.notice} />
    )
  } else {
    content = (
      <RecordStatus error={query.isFetching ? undefined : query.error} notFoundText={NOT_FOUND} listPath={listPath}
        onRetry={() => void query.refetch()} />
    )
  }
  return (
    <>
      <PageHeader title={INVOICES_TITLE} description={INVOICES_DESCRIPTION} />
      {content}
    </>
  )
}
