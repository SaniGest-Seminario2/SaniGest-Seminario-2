import { useState } from 'react'
import { Link, useLocation, useParams } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { DocumentLines, DocumentTotals } from '@/features/invoices/DocumentParts'
import styles from '@/features/invoices/InvoiceDetailPage.module.css'
import { INCOME_TYPE_LABELS } from '@/features/invoices/model/types'
import { InvoicesGuard } from '@/features/invoices/InvoicesGuard'
import { useInvoicesAccess } from '@/features/invoices/model/invoicesAccess'
import { getErrorMessage } from '@/shared/api'
import { RecordStatus } from '@/shared/components/RecordStatus'
import { useSavedNotice } from '@/shared/hooks/useSavedNotice'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatTaxId } from '@/shared/lib/dominicanTaxId'
import { listPathFrom } from '@/shared/lib/recordNavigation'
import { Alert, Button, DetailList, LinkButton, PageHeader, Panel } from '@/shared/ui'
import { useChangeRecurringInvoiceStatusMutation, useGetRecurringInvoiceQuery } from './api/recurringInvoicesApi'
import { RECURRING_NOT_FOUND } from './EditRecurringPage'
import { FREQUENCY_LABELS, RECURRING_PATH, recurringPath, STATUS_NOTES, type RecurringDetail } from './model/types'
import { RECURRING_DESCRIPTION, RECURRING_TITLE } from './RecurringListPage'
import { RecurringStatusBadge } from './RecurringStatusBadge'

export const CHANGED = 'La factura recurrente cambió mientras la veías. Revisa su estado e inténtalo de nuevo.'

export function RecurringDetailRoute() {
  const { recurringId = '' } = useParams()
  return <InvoicesGuard need="read"><RecurringDetailPage key={recurringId} id={recurringId} /></InvoicesGuard>
}

function RecurringDetailPage({ id }: { id: string }) {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { state } = useLocation()
  const listPath = listPathFrom(state, RECURRING_PATH)
  const saved = useSavedNotice()
  const { data, error, isFetching, refetch } = useGetRecurringInvoiceQuery({ companyId, id }, { refetchOnMountOrArgChange: true })
  return (
    <>
      <PageHeader title={RECURRING_TITLE} description={RECURRING_DESCRIPTION} />
      {saved && <Alert variant="success">Factura recurrente guardada</Alert>}
      {data && !error
        ? <RecurringCard recurring={data} listPath={listPath} />
        : <RecordStatus error={isFetching ? undefined : error} listPath={listPath} onRetry={() => void refetch()} notFoundText={RECURRING_NOT_FOUND} />}
    </>
  )
}

function RecurringCard({ recurring: r, listPath }: { recurring: RecurringDetail; listPath: string }) {
  const { canUpdate } = useInvoicesAccess()
  const [changeStatus, changing] = useChangeRecurringInvoiceStatusMutation()
  const [problem, setProblem] = useState<string | null>(null)

  async function setStatus(status: 'ACTIVE' | 'PAUSED') {
    setProblem(null)
    try {
      await changeStatus({ companyId: r.companyId, id: r.id, version: r.version, status }).unwrap()
    } catch (error) {
      setProblem(getErrorMessage(error, { 409: CHANGED }))
    }
  }

  return (
    <Panel as="article" className={styles.panel}>
      {problem && <Alert variant="error">{problem}</Alert>}
      <div className={styles.header}>
        <h2>{r.customerName}</h2>
        <LinkButton to={listPath}>Volver al listado</LinkButton>
      </div>
      <div className={styles.status}>
        <RecurringStatusBadge status={r.status} />
        <span>{STATUS_NOTES[r.status]}</span>
      </div>
      <div className={styles.content}>
        <DetailList items={[
          { label: 'Cliente', value: r.customerTaxId ? `${r.customerName} · RNC/Cédula ${formatTaxId(r.customerTaxId)}` : r.customerName },
          { label: 'Frecuencia', value: FREQUENCY_LABELS[r.frequency] },
          { label: 'Próxima factura', value: r.status === 'ACTIVE' ? formatBusinessDate(r.nextDate) : '—' },
          { label: 'Fecha de fin', value: r.endDate ? formatBusinessDate(r.endDate) : 'Sin fin' },
          { label: 'Condición de pago', value: r.creditDays > 0 ? `Crédito a ${r.creditDays} ${r.creditDays === 1 ? 'día' : 'días'}` : 'Contado' },
          { label: 'Tipo de ingreso', value: INCOME_TYPE_LABELS[r.incomeType] },
          { label: 'Última factura creada', value: r.lastInvoice && <Link to={`/invoices/${r.lastInvoice.id}`}>{r.lastInvoice.number}</Link> },
          { label: 'Observaciones', value: r.notes },
        ]} />
        <DocumentLines lines={r.lines} />
        <DocumentTotals lines={r.lines} totals={r.totals} totalLabel="Total de cada factura" />
      </div>
      {canUpdate && (
        <div className={styles.actions}>
          {r.status === 'ACTIVE' && <Button variant="secondary" loading={changing.isLoading} onClick={() => void setStatus('PAUSED')}>Pausar</Button>}
          {r.status === 'PAUSED' && <Button variant="secondary" loading={changing.isLoading} onClick={() => void setStatus('ACTIVE')}>Reanudar</Button>}
          <LinkButton variant="primary" to={`${recurringPath(r.id)}/edit`} state={{ from: listPath }}>Editar</LinkButton>
        </div>
      )}
    </Panel>
  )
}
