import { useState } from 'react'
import { getErrorMessage } from '@/errors/apiError'
import { useSingleSubmit } from '@/hooks/common/useSingleSubmit'
import { translator } from '@/shared/i18n'
import { formatBusinessDate, todayIso } from '@/shared/lib/businessDate'
import { formatDateTime } from '@/shared/lib/formatDate'
import { Alert, Button, ConfirmDialog, DataTable, Panel, type Column } from '@/components/ui'
import { useGetTaxFilingsQuery, useUndoTaxFilingMutation } from '@/apis/reports/taxFilingsApi'
import { UNDO_FILED, FILING_CHANGED, MARK_FILED } from '@/constants/reports'
import { MarkFiledDialog } from './MarkFiledDialog'
import { monthLabel } from '@/services/reports/monthClosing'
import { useReportsAccess } from '@/hooks/access/reportsAccess'
import { filingState, FORM_LABELS, formDueDate, type TaxFilingEvent, type TaxForm } from '@/services/reports/taxFilings'
import type { TaxReportParams } from '@/services/reports/taxReport'
import styles from './Reports.module.css'

const t = translator('reports')
const common = translator('common')
const doc = translator('documents')

const COLUMNS: readonly Column<TaxFilingEvent>[] = [
  { key: 'date', header: doc('date'), render: (filingEvent) => formatDateTime(filingEvent.occurredAt) },
  { key: 'action', header: t('actionHeader'), render: (filingEvent) => (filingEvent.action === 'FILED' ? t('filedOn', { date: formatBusinessDate(filingEvent.filedOn) }) : t('unmarked')) },
  { key: 'actor', header: t('user'), render: (filingEvent) => filingEvent.actorName ?? '—' },
]

/** Whether the month's form was already filed. Whoever sees the reports sees it; marking it requires `REPORTS_EXPORT`. */
export function FilingPanel({ companyId, month, form }: TaxReportParams & { form: TaxForm }) {
  const { canExport } = useReportsAccess()
  const { currentData, error, isFetching, refetch } = useGetTaxFilingsQuery({ companyId, month }, { refetchOnMountOrArgChange: true })
  const [dialog, setDialog] = useState<'mark' | 'undo' | null>(null)
  const [failure, setFailure] = useState<string | null>(null)
  const [undo] = useUndoTaxFilingMutation()
  const [confirmUndo, undoing] = useSingleSubmit<void>(async () => {
    const { error: rejected } = await undo({ companyId, month, form })
    if (rejected) setFailure(getErrorMessage(rejected, { 409: FILING_CHANGED }))
    else setDialog(null)
  })
  if (!currentData) {
    if (!error || isFetching) return null
    return (
      <Alert variant="error">
        <p>{t('filingFailed', { form: FORM_LABELS[form], reason: getErrorMessage(error) })}</p>
        <Button variant="link" onClick={() => void refetch()}>{common('retry')}</Button>
      </Alert>
    )
  }
  const filing = currentData.filings.find((filing) => filing.form === form)
  const state = filingState(filing, form, month, todayIso())
  // An unfinished month is not filed yet.
  if (state === 'IN_PROGRESS') return null
  const events = currentData.events.filter((event) => event.form === form)
  const due = formatBusinessDate(formDueDate(form, month))
  return (
    <Panel className={styles.report}>
      <div className={styles.head}>
        <h2>
          {filing ? t('filedOn', { date: formatBusinessDate(filing.filedOn) }) : t(state === 'OVERDUE' ? 'overdueSince' : 'pendingUntil', { date: due })}
        </h2>
        {canExport && (filing
          ? <Button variant="secondary" onClick={() => { setFailure(null); setDialog('undo') }}>{UNDO_FILED}</Button>
          : <Button variant="secondary" onClick={() => setDialog('mark')}>{MARK_FILED}</Button>)}
      </div>
      {filing?.actorName && <p className={styles.note}>{t('markedBy', { name: filing.actorName })}</p>}
      {/* With a single mark the history says nothing new. */}
      {events.length > 1 && (
        <details>
          <summary>{t('history')}</summary>
          <DataTable bare caption={t('historyOf', { form: FORM_LABELS[form] })} columns={COLUMNS} rows={events} rowKey={(filingEvent) => `${filingEvent.occurredAt}${filingEvent.action}`} />
        </details>
      )}
      {dialog === 'mark' && <MarkFiledDialog companyId={companyId} month={month} form={form} onClose={() => setDialog(null)} />}
      <ConfirmDialog open={dialog === 'undo'} title={UNDO_FILED} confirmLabel={UNDO_FILED} loading={undoing} error={failure}
        description={t('undoText', { form: FORM_LABELS[form], month: monthLabel(month) })}
        onConfirm={() => void confirmUndo()} onCancel={() => setDialog(null)} />
    </Panel>
  )
}
