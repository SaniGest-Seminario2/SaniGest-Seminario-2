import { skipToken } from '@reduxjs/toolkit/query'
import { useMemo } from 'react'
import { useLocation, useParams } from 'react-router'
import { useActiveCompanyId } from '@/features/company/useActiveCompanyId'
import { useGetQuoteQuery } from '@/features/quotes/api/quotesApi'
import { RecordNotFound, RecordStatus } from '@/shared/components/RecordStatus'
import { useRecordEditor } from '@/shared/hooks/useRecordEditor'
import { translator } from '@/shared/i18n'
import { listPathFrom } from '@/shared/lib/recordNavigation'
import { Alert, LinkButton, PageHeader, Panel } from '@/shared/ui'
import { useGetInvoiceQuery, useLazyGetInvoiceQuery, useUpdateInvoiceMutation } from '@/features/invoices/api/invoicesApi'
import { InvoiceForm, type InvoiceSubmit } from '@/features/invoices/InvoiceForm'
import { InvoicesGuard } from '@/features/invoices/InvoicesGuard'
import { ALREADY_ISSUED, INVOICES_TITLE, UNCERTAIN } from '@/features/invoices/model/texts'
import { toInvoiceRequest } from '@/features/invoices/model/mappers'
import { INVOICE_FORM_FIELDS, type InvoiceFormValues } from '@/features/invoices/model/schemas'
import type { InvoiceDetail, InvoiceLine } from '@/features/invoices/model/types'

const t = translator('invoices')
const common = translator('common')

const NOT_FOUND = t('notFound')
const pricesOf = (lines: readonly InvoiceLine[]) => Object.fromEntries(lines.map((l) => [l.productId, l.unitPrice]))

export function EditInvoiceRoute() {
  const { invoiceId = '' } = useParams()
  return <InvoicesGuard need="update"><EditInvoicePage key={invoiceId} id={invoiceId} /></InvoicesGuard>
}

/** Drafts only: an issued invoice is immutable (the server answers 409). */
function EditInvoicePage({ id }: { id: string }) {
  const companyId = useActiveCompanyId() as number
  const { state } = useLocation()
  const listPath = listPathFrom(state, '/invoices')
  const detailPath = `/invoices/${id}`
  const query = useGetInvoiceQuery({ companyId, id }, { refetchOnMountOrArgChange: true })
  const [fetchInvoice] = useLazyGetInvoiceQuery()
  const [updateInvoice] = useUpdateInvoiceMutation()
  const issued = (
    <Alert variant="error">
      <p>{ALREADY_ISSUED}</p>
      <LinkButton to={detailPath} state={{ from: listPath }}>{common('viewDetail')}</LinkButton>
    </Alert>
  )
  const editor = useRecordEditor<InvoiceDetail, InvoiceFormValues, InvoiceSubmit>({
    query,
    fields: INVOICE_FORM_FIELDS,
    save: ({ values, status }, version) =>
      updateInvoice({ companyId, id, body: { ...toInvoiceRequest(values, status), version } }).unwrap(),
    reload: () => fetchInvoice({ companyId, id }).unwrap(),
    // Another user issued it while it was being edited.
    explainConflict: (current) => (current.status === 'ISSUED' ? issued : null),
    uncertainNotice: (
      <Alert variant="error">
        <p>{UNCERTAIN}</p>
        <LinkButton to={listPath}>{common('checkList')}</LinkButton>
      </Alert>
    ),
    detailPath,
    from: { from: listPath },
  })

  const quoteRef = editor.record?.status === 'DRAFT' ? editor.record.quote : null
  const quote = useGetQuoteQuery(quoteRef ? { companyId, id: quoteRef.id } : skipToken)
  // Those of the quote, or the ones a recurring draft already has (same as Billing when saving).
  const agreed = useMemo(() => {
    if (quote.data) return { prices: pricesOf(quote.data.lines), hint: t('quotedPrice', { number: quote.data.number }) }
    if (!editor.record?.recurringInvoiceId) return undefined
    return { prices: pricesOf(editor.record.lines), hint: t('recurringPrice') }
  }, [quote.data, editor.record])

  let content
  if (editor.isGone) {
    content = <RecordNotFound text={NOT_FOUND} listPath={listPath} />
  } else if (editor.record?.status === 'ISSUED') {
    content = <Panel as="article">{issued}</Panel>
  } else if (quoteRef && !quote.data) {
    // Without its prices, the form would show the catalog's.
    content = (
      <RecordStatus error={quote.isFetching ? undefined : quote.error} notFoundText={NOT_FOUND} listPath={listPath}
        onRetry={() => void quote.refetch()} />
    )
  } else if (editor.record) {
    // The `key` remounts the form when another version is loaded.
    content = (
      <InvoiceForm key={editor.record.version} companyId={companyId} draft={editor.record} agreed={agreed}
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
      <PageHeader nested title={INVOICES_TITLE} />
      {content}
    </>
  )
}
