import { useState } from 'react'
import { getErrorMessage } from '@/shared/api'
import { useSingleSubmit } from '@/shared/hooks/useSingleSubmit'
import { formatBusinessDate, todayIso } from '@/shared/lib/businessDate'
import { formatDateTime } from '@/shared/lib/formatDate'
import { Alert, Button, ConfirmDialog, DataTable, Panel, type Column } from '@/shared/ui'
import { useGetTaxFilingsQuery, useUndoTaxFilingMutation } from './api/taxFilingsApi'
import { FILING_CHANGED, MARK_FILED, MarkFiledDialog } from './MarkFiledDialog'
import { monthLabel } from './model/monthClosing'
import { useReportsAccess } from './model/reportsAccess'
import { filingState, FORM_LABELS, formDueDate, type TaxFilingEvent, type TaxForm } from './model/taxFilings'
import type { TaxReportParams } from './model/taxReport'
import styles from './Reports.module.css'

export const UNDO_FILED = 'Quitar la marca'

const COLUMNS: readonly Column<TaxFilingEvent>[] = [
  { key: 'date', header: 'Fecha', render: (e) => formatDateTime(e.occurredAt) },
  { key: 'action', header: 'Acción', render: (e) => (e.action === 'FILED' ? `Presentado el ${formatBusinessDate(e.filedOn)}` : 'Marca quitada') },
  { key: 'actor', header: 'Usuario', render: (e) => e.actorName ?? '—' },
]

/** Si el formato del mes ya se presentó. Lo ve quien ve los reportes; marcarlo requiere `REPORTS_EXPORT`. */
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
        <p>No se pudo saber si el {FORM_LABELS[form]} ya se presentó. {getErrorMessage(error)}</p>
        <Button variant="link" onClick={() => void refetch()}>Reintentar</Button>
      </Alert>
    )
  }
  const filing = currentData.filings.find((f) => f.form === form)
  const state = filingState(filing, form, month, todayIso())
  // Un mes sin terminar aún no se declara.
  if (state === 'IN_PROGRESS') return null
  const events = currentData.events.filter((e) => e.form === form)
  const due = formatBusinessDate(formDueDate(form, month))
  return (
    <Panel className={styles.report}>
      <div className={styles.head}>
        <h2>
          {filing ? `Presentado el ${formatBusinessDate(filing.filedOn)}` : state === 'OVERDUE' ? `Sin presentar: venció el ${due}` : `Pendiente de presentar: vence el ${due}`}
        </h2>
        {canExport && (filing
          ? <Button variant="secondary" onClick={() => { setFailure(null); setDialog('undo') }}>{UNDO_FILED}</Button>
          : <Button variant="secondary" onClick={() => setDialog('mark')}>{MARK_FILED}</Button>)}
      </div>
      {filing?.actorName && <p className={styles.note}>Lo marcó {filing.actorName}.</p>}
      {/* Con una sola marca el historial no dice nada nuevo. */}
      {events.length > 1 && (
        <details>
          <summary>Historial</summary>
          <DataTable bare caption={`Historial del ${FORM_LABELS[form]}`} columns={COLUMNS} rows={events} rowKey={(e) => `${e.occurredAt}${e.action}`} />
        </details>
      )}
      {dialog === 'mark' && <MarkFiledDialog companyId={companyId} month={month} form={form} onClose={() => setDialog(null)} />}
      <ConfirmDialog open={dialog === 'undo'} title={UNDO_FILED} confirmLabel={UNDO_FILED} loading={undoing} error={failure}
        description={`El ${FORM_LABELS[form]} de ${monthLabel(month)} volverá a salir como pendiente. No cambia nada en la DGII, y el cambio queda en el historial.`}
        onConfirm={() => void confirmUndo()} onCancel={() => setDialog(null)} />
    </Panel>
  )
}
