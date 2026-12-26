import { useLocation, useParams } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { InvoicesGuard } from '@/features/invoices/InvoicesGuard'
import { RecordNotFound, RecordStatus } from '@/shared/components/RecordStatus'
import { useRecordEditor } from '@/shared/hooks/useRecordEditor'
import { listPathFrom } from '@/shared/lib/recordNavigation'
import { Alert, LinkButton, PageHeader, Panel } from '@/shared/ui'
import { useGetQuoteQuery, useLazyGetQuoteQuery, useUpdateQuoteMutation } from './api/quotesApi'
import { QUOTE_FORM_FIELDS, toQuoteRequest, type QuoteFormOutput, type QuoteFormValues } from './model/form'
import { isEditable, quotePath, QUOTES_PATH, type QuoteDetail } from './model/types'
import { QuoteForm } from './QuoteForm'
import { QUOTES_DESCRIPTION, QUOTES_TITLE } from './QuotesListPage'

export const QUOTE_NOT_FOUND = 'Esta cotización no existe o ya no está disponible.'
export const NOT_EDITABLE = 'Esta cotización ya se facturó o fue rechazada y no puede editarse.'

export function EditQuoteRoute() {
  const { quoteId = '' } = useParams()
  return <InvoicesGuard need="update"><EditQuotePage key={quoteId} id={quoteId} /></InvoicesGuard>
}

function EditQuotePage({ id }: { id: string }) {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { state } = useLocation()
  const listPath = listPathFrom(state, QUOTES_PATH)
  const detailPath = quotePath(id)
  const query = useGetQuoteQuery({ companyId, id }, { refetchOnMountOrArgChange: true })
  const [fetchQuote] = useLazyGetQuoteQuery()
  const [updateQuote] = useUpdateQuoteMutation()
  const closed = (
    <Alert variant="error">
      <p>{NOT_EDITABLE}</p>
      <LinkButton to={detailPath} state={{ from: listPath }}>Ver detalle</LinkButton>
    </Alert>
  )
  const editor = useRecordEditor<QuoteDetail, QuoteFormValues, QuoteFormOutput>({
    query,
    fields: QUOTE_FORM_FIELDS,
    save: (values, version) => updateQuote({ companyId, id, body: { ...toQuoteRequest(values), version } }).unwrap(),
    reload: () => fetchQuote({ companyId, id }).unwrap(),
    explainConflict: (current) => (isEditable(current) ? null : closed),
    detailPath,
    from: { from: listPath },
  })

  let content
  if (editor.isGone) {
    content = <RecordNotFound text={QUOTE_NOT_FOUND} listPath={listPath} />
  } else if (editor.record && !isEditable(editor.record)) {
    content = <Panel as="article">{closed}</Panel>
  } else if (editor.record) {
    content = (
      <QuoteForm key={editor.record.version} companyId={companyId} quote={editor.record}
        onSubmit={(values, setError) => editor.submit(values, setError)} onCancel={editor.cancel} notice={editor.notice} />
    )
  } else {
    content = (
      <RecordStatus error={query.isFetching ? undefined : query.error} notFoundText={QUOTE_NOT_FOUND} listPath={listPath}
        onRetry={() => void query.refetch()} />
    )
  }
  return (
    <>
      <PageHeader title={QUOTES_TITLE} description={QUOTES_DESCRIPTION} />
      {content}
    </>
  )
}
