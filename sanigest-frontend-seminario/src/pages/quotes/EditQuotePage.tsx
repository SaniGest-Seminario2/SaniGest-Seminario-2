import { useLocation, useParams } from 'react-router'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { InvoicesGuard } from '@/components/invoices/InvoicesGuard'
import { RecordNotFound, RecordStatus } from '@/components/common/RecordStatus'
import { RecordNotice } from '@/components/common/RecordNotice'
import { useRecordEditor } from '@/hooks/common/useRecordEditor'
import { translator } from '@/shared/i18n'
import { listPathFrom } from '@/shared/lib/recordNavigation'
import { Alert, LinkButton, PageHeader, Panel } from '@/components/ui'
import { useGetQuoteQuery, useLazyGetQuoteQuery, useUpdateQuoteMutation } from '@/apis/quotes/quotesApi'
import { QUOTE_FORM_FIELDS, toQuoteRequest, type QuoteFormOutput, type QuoteFormValues } from '@/services/quotes/quoteForm'
import { isEditable, type QuoteDetail } from '@/types/quotes'
import { quotePath, QUOTES_PATH } from '@/services/invoices/paths'
import { QuoteForm } from '@/components/quotes/QuoteForm'
import { QUOTE_NOT_FOUND, NOT_EDITABLE, QUOTES_TITLE } from '@/constants/quotes'

const common = translator('common')

export function EditQuoteRoute() {
  const { quoteId = '' } = useParams()
  return <InvoicesGuard need="update"><EditQuotePage key={quoteId} id={quoteId} /></InvoicesGuard>
}

function EditQuotePage({ id }: { id: string }) {
  const companyId = useActiveCompanyId() as number
  const { state } = useLocation()
  const listPath = listPathFrom(state, QUOTES_PATH)
  const detailPath = quotePath(id)
  const query = useGetQuoteQuery({ companyId, id }, { refetchOnMountOrArgChange: true })
  const [fetchQuote] = useLazyGetQuoteQuery()
  const [updateQuote] = useUpdateQuoteMutation()
  const closed = (
    <Alert variant="error">
      <p>{NOT_EDITABLE}</p>
      <LinkButton to={detailPath} state={{ from: listPath }}>{common('viewDetail')}</LinkButton>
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
        onSubmit={(values, setError) => editor.submit(values, setError)} onCancel={editor.cancel} notice={editor.notice && <RecordNotice notice={editor.notice} />} />
    )
  } else {
    content = (
      <RecordStatus error={query.isFetching ? undefined : query.error} notFoundText={QUOTE_NOT_FOUND} listPath={listPath}
        onRetry={() => void query.refetch()} />
    )
  }
  return (
    <>
      <PageHeader nested title={QUOTES_TITLE} />
      {content}
    </>
  )
}
