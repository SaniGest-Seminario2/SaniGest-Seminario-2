import { useState } from 'react'
import { Link, useLocation, useNavigate, useParams } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { DocumentHeader, DocumentLines, DocumentTotals } from '@/features/invoices/DocumentParts'
import styles from '@/features/invoices/InvoiceDetailPage.module.css'
import { InvoicesGuard } from '@/features/invoices/InvoicesGuard'
import { useInvoicesAccess } from '@/features/invoices/model/invoicesAccess'
import { useGetCompanyQuery } from '@/features/team/api/teamApi'
import { getErrorMessage, isUncertainWrite } from '@/shared/api'
import { RecordStatus } from '@/shared/components/RecordStatus'
import { useSavedNotice } from '@/shared/hooks/useSavedNotice'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatTaxId } from '@/shared/lib/dominicanTaxId'
import { listPathFrom } from '@/shared/lib/recordNavigation'
import { Alert, Button, ConfirmDialog, DetailList, LinkButton, PageHeader, Panel } from '@/shared/ui'
import { useChangeQuoteStatusMutation, useConvertQuoteMutation, useGetQuoteQuery } from './api/quotesApi'
import { QUOTE_NOT_FOUND } from './EditQuotePage'
import { isEditable, quotePath, QUOTES_PATH, type QuoteDetail } from './model/types'
import { QUOTES_DESCRIPTION, QUOTES_TITLE } from './QuotesListPage'
import { QuoteStatusBadge } from './QuoteStatusBadge'

export const CONVERT_NOTE = 'Se creará un borrador de factura con estos precios. Podrás revisarlo antes de emitirlo.'
export const EXPIRED_NOTE = 'Su validez terminó. Edítala para ampliarla con los precios actuales y poder facturarla.'
export const CHANGED = 'La cotización cambió mientras la veías. Revisa su estado e inténtalo de nuevo.'
const UNCERTAIN = 'El servidor no respondió a tiempo. Inténtalo de nuevo: no se creará otra factura.'
export const NOT_FISCAL = 'Este documento es una cotización: no es una factura ni tiene valor fiscal.'

export function QuoteDetailRoute() {
  const { quoteId = '' } = useParams()
  return <InvoicesGuard need="read"><QuoteDetailPage key={quoteId} id={quoteId} /></InvoicesGuard>
}

function QuoteDetailPage({ id }: { id: string }) {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { state } = useLocation()
  const listPath = listPathFrom(state, QUOTES_PATH)
  const saved = useSavedNotice()
  const { data, error, isFetching, refetch } = useGetQuoteQuery({ companyId, id }, { refetchOnMountOrArgChange: true })
  return (
    <>
      <div className={styles.screenOnly}>
        <PageHeader title={QUOTES_TITLE} description={QUOTES_DESCRIPTION} />
      </div>
      {saved && <Alert variant="success">Cotización guardada</Alert>}
      {data && !error
        ? <QuoteCard quote={data} listPath={listPath} />
        : <RecordStatus error={isFetching ? undefined : error} listPath={listPath} onRetry={() => void refetch()} notFoundText={QUOTE_NOT_FOUND} />}
    </>
  )
}

function QuoteCard({ quote: q, listPath }: { quote: QuoteDetail; listPath: string }) {
  const navigate = useNavigate()
  const { canUpdate } = useInvoicesAccess()
  const { data: company } = useGetCompanyQuery(q.companyId)
  const [convert, converting] = useConvertQuoteMutation()
  const [changeStatus, changing] = useChangeQuoteStatusMutation()
  const [confirming, setConfirming] = useState(false)
  const [problem, setProblem] = useState<string | null>(null)
  const key = { companyId: q.companyId, id: q.id, version: q.version }
  const explain = (error: unknown) => setProblem(isUncertainWrite(error) ? UNCERTAIN : getErrorMessage(error, { 409: CHANGED }))

  async function toInvoice() {
    setProblem(null)
    try {
      const { invoice } = await convert(key).unwrap()
      if (invoice) void navigate(`/invoices/${invoice.id}/edit`)
    } catch (error) {
      setConfirming(false)
      explain(error)
    }
  }
  async function setStatus(status: 'OPEN' | 'REJECTED') {
    setProblem(null)
    try {
      await changeStatus({ ...key, status }).unwrap()
    } catch (error) {
      explain(error)
    }
  }

  return (
    <Panel as="article" className={styles.panel}>
      {problem && <Alert variant="error">{problem}</Alert>}
      <DocumentHeader title="Cotización" name={company?.name} taxId={company?.taxId} details={company} />
      <div className={styles.header}>
        <h2>{q.number} · {q.customerName}</h2>
        <LinkButton to={listPath} className={styles.screenOnly}>Volver al listado</LinkButton>
      </div>
      <div className={`${styles.status} ${styles.screenOnly}`}>
        <QuoteStatusBadge status={q.status} />
        {q.status === 'EXPIRED' && <span>{EXPIRED_NOTE}</span>}
        {q.invoice && <span>Convertida en la factura <Link to={`/invoices/${q.invoice.id}`}>{q.invoice.number}</Link></span>}
      </div>
      <div className={styles.content}>
        <DetailList items={[
          { label: 'Cliente', value: q.customerTaxId ? `${q.customerName} · RNC/Cédula ${formatTaxId(q.customerTaxId)}` : q.customerName },
          { label: 'Fecha', value: formatBusinessDate(q.issueDate) },
          { label: 'Válida hasta', value: formatBusinessDate(q.validUntil) },
          { label: 'Observaciones', value: q.notes },
        ]} />
        <DocumentLines lines={q.lines} />
        <DocumentTotals lines={q.lines} totals={q.totals} totalLabel="Total de la cotización" />
        <p>{NOT_FISCAL}</p>
      </div>
      <div className={`${styles.actions} ${styles.screenOnly}`}>
        <Button variant="secondary" onClick={() => window.print()}>Imprimir</Button>
        {canUpdate && q.status === 'REJECTED' && (
          <Button variant="secondary" loading={changing.isLoading} onClick={() => void setStatus('OPEN')}>Reabrir</Button>
        )}
        {canUpdate && isEditable(q) && (
          <>
            <Button variant="secondary" loading={changing.isLoading} onClick={() => void setStatus('REJECTED')}>Marcar como rechazada</Button>
            <LinkButton variant={q.status === 'EXPIRED' ? 'primary' : undefined} to={`${quotePath(q.id)}/edit`} state={{ from: listPath }}>Editar</LinkButton>
          </>
        )}
        {canUpdate && q.status === 'OPEN' && <Button onClick={() => setConfirming(true)}>Convertir en factura</Button>}
      </div>
      <ConfirmDialog open={confirming} title="¿Convertir en factura?" confirmLabel="Crear borrador" description={<p>{CONVERT_NOTE}</p>}
        loading={converting.isLoading} onConfirm={() => void toInvoice()} onCancel={() => setConfirming(false)} />
    </Panel>
  )
}
