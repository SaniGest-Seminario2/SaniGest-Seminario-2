import { zodResolver } from '@hookform/resolvers/zod'
import { useState } from 'react'
import { useForm, useWatch } from 'react-hook-form'
import { usePermission } from '@/features/company/usePermission'
import { getErrorMessage } from '@/shared/api'
import { FormNotice } from '@/shared/components/FormNotice'
import { applyServerErrors } from '@/shared/forms/applyServerErrors'
import { useSingleSubmit } from '@/shared/hooks/useSingleSubmit'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatDateTime } from '@/shared/lib/formatDate'
import { Actions, Alert, Button, DataTable, Modal, Panel, SelectField, Spinner, TextAreaField, type Column } from '@/shared/ui'
import { useCloseMonthMutation, useGetMonthClosingQuery, useReopenMonthMutation } from './api/monthClosingApi'
import {
  addMonths, closableMonths, endOfMonth, monthLabel, REASON_MAX, reopenableMonths, reopenSchema, type MonthClosing, type MonthClosingEvent,
} from './model/monthClosing'
import styles from './Reports.module.css'

export const MONTH_CLOSING = 'Cierre de mes'
export const CLOSE_MONTH = 'Cerrar mes'
export const REOPEN_MONTH = 'Reabrir mes'
export const NOTHING_CLOSED = 'Ningún mes está cerrado'
export const STATE_CHANGED = 'Alguien cambió el cierre mientras tanto. Revisa el estado actual e inténtalo de nuevo.'
const NOTE = 'Con un mes cerrado nadie registra, edita ni anula facturas, compras, recepciones, cobros, pagos ni movimientos con '
  + 'fecha en él o en los anteriores. Una nota de crédito lleva la fecha del día en que se emite, así que no cambia el mes de su factura.'

const COLUMNS: readonly Column<MonthClosingEvent>[] = [
  { key: 'date', header: 'Fecha', render: (e) => formatDateTime(e.occurredAt) },
  { key: 'action', header: 'Acción', render: (e) => (e.action === 'CLOSED' ? 'Cierre' : 'Reapertura') },
  { key: 'month', header: 'Mes', render: (e) => monthLabel(e.month) },
  { key: 'reason', header: 'Motivo', render: (e) => e.reason ?? '—' },
  { key: 'actor', header: 'Usuario', render: (e) => e.actorName ?? '—' },
]

const options = (months: readonly string[]) => months.map((value) => ({ value, label: monthLabel(value) }))

/** Requiere `FINANCE_READ`; cerrar, `MONTHS_CLOSE`; reabrir, `MONTHS_REOPEN`. */
export function MonthClosingPanel({ companyId }: { companyId: number }) {
  const { data, error, isFetching, refetch } = useGetMonthClosingQuery({ companyId }, { refetchOnMountOrArgChange: true })
  const canClose = usePermission('MONTHS_CLOSE')
  const canReopen = usePermission('MONTHS_REOPEN')
  const [dialog, setDialog] = useState<'close' | 'reopen' | null>(null)
  const [busy, setBusy] = useState(false)

  if (!data) {
    return error && !isFetching
      ? (
        <Alert variant="error">
          <p>{getErrorMessage(error)}</p>
          <Button variant="link" onClick={() => void refetch()}>Reintentar</Button>
        </Alert>
      )
      : <Spinner />
  }
  const closable = closableMonths(data)
  const reopenable = reopenableMonths(data)
  const done = () => setDialog(null)
  return (
    <>
      <Panel className={styles.report}>
        <div className={styles.head}>
          <h2>{data.closedThrough === null ? NOTHING_CLOSED : `Libros cerrados hasta el ${formatBusinessDate(data.closedThrough)}`}</h2>
          {canReopen && reopenable.length > 0 && <Button variant="secondary" onClick={() => setDialog('reopen')}>{REOPEN_MONTH}</Button>}
          {canClose && closable.length > 0 && <Button onClick={() => setDialog('close')}>{CLOSE_MONTH}</Button>}
        </div>
        {closable.length === 0 && <p>Todos los meses terminados están cerrados.</p>}
        <p className={styles.note}>{NOTE}</p>
      </Panel>
      {data.events.length > 0 && (
        <DataTable caption="Historial de cierres" columns={COLUMNS} rows={data.events} rowKey={(e) => `${e.occurredAt}${e.month}${e.action}`} />
      )}
      <Modal open={dialog === 'close'} title={CLOSE_MONTH} onClose={done} busy={busy}>
        {dialog === 'close' && <CloseForm companyId={companyId} closing={data} months={closable} onBusy={setBusy} onDone={done} />}
      </Modal>
      <Modal open={dialog === 'reopen'} title={REOPEN_MONTH} onClose={done} busy={busy}>
        {dialog === 'reopen' && <ReopenForm companyId={companyId} closing={data} months={reopenable} onBusy={setBusy} onDone={done} />}
      </Modal>
    </>
  )
}

type FormProps = {
  companyId: number
  closing: MonthClosing
  /** Los que se pueden elegir; nunca vacío al abrir. Si otra persona se adelanta, la consulta los cambia. */
  months: readonly string[]
  onBusy: (busy: boolean) => void
  onDone: () => void
}

function CloseForm({ companyId, closing, months, onBusy, onDone }: FormProps) {
  // Lo normal es cerrar el siguiente al último cerrado; la primera vez, el último terminado.
  const [month, setMonth] = useState(closing.closedThrough === null ? months[0] : months[months.length - 1])
  const [closeMonth] = useCloseMonthMutation()
  const [notice, setNotice] = useState<string | null>(null)
  const [submit, saving] = useSingleSubmit(async (value: string) => {
    onBusy(true)
    try {
      const { error } = await closeMonth({ companyId, month: value })
      if (error) setNotice(getErrorMessage(error, { 409: STATE_CHANGED }))
      else onDone()
    } finally {
      onBusy(false)
    }
  })
  return (
    <form onSubmit={(event) => { event.preventDefault(); void submit(month) }} noValidate className={styles.form}>
      <FormNotice>{notice && <Alert variant="error">{notice}</Alert>}</FormNotice>
      <SelectField label="Mes" options={options(months)} value={month} onChange={(e) => setMonth(e.target.value)} disabled={saving} />
      <p>
        Nadie podrá registrar, editar ni anular nada con fecha hasta el {formatBusinessDate(endOfMonth(month))}. Los borradores se
        conservan, pero para registrarlos habrá que cambiarles la fecha.
      </p>
      <Actions>
        <Button variant="secondary" onClick={onDone} disabled={saving}>Cancelar</Button>
        <Button type="submit" loading={saving} loadingText="Cerrando…">Cerrar {monthLabel(month)}</Button>
      </Actions>
    </form>
  )
}

function ReopenForm({ companyId, closing, months, onBusy, onDone }: FormProps) {
  const { register, handleSubmit, setError, control, formState: { errors } } = useForm<{ month: string; reason: string }>({
    resolver: zodResolver(reopenSchema), defaultValues: { month: months[0], reason: '' },
  })
  const [reopenMonth] = useReopenMonthMutation()
  const [notice, setNotice] = useState<string | null>(null)
  const [submit, saving] = useSingleSubmit(async (values: { month: string; reason: string }) => {
    onBusy(true)
    try {
      const { error } = await reopenMonth({ companyId, ...values })
      if (!error) onDone()
      else if ('status' in error && error.status === 409) setNotice(STATE_CHANGED)
      else setNotice(applyServerErrors(error, setError, ['month', 'reason']))
    } finally {
      onBusy(false)
    }
  })
  const month = useWatch({ control, name: 'month' })
  const last = closing.closedThrough?.slice(0, 7) ?? month
  return (
    <form onSubmit={(event) => void handleSubmit((values) => submit(values))(event)} noValidate className={styles.form}>
      <FormNotice>{notice && <Alert variant="error">{notice}</Alert>}</FormNotice>
      <SelectField label="Mes" options={options(months)} error={errors.month?.message} disabled={saving} {...register('month')} />
      <p>
        {month < last ? `Se reabren todos los meses desde ${monthLabel(month)} hasta ${monthLabel(last)}. ` : ''}
        Los libros quedarán cerrados hasta el {formatBusinessDate(endOfMonth(addMonths(month, -1)))}. Si ya declaraste impuestos con
        estas cifras, un cambio puede obligarte a rectificar.
      </p>
      <TextAreaField label="Motivo" required rows={3} maxLength={REASON_MAX} error={errors.reason?.message} {...register('reason')} />
      <Actions>
        <Button variant="secondary" onClick={onDone} disabled={saving}>Cancelar</Button>
        <Button type="submit" variant="danger" loading={saving} loadingText="Reabriendo…">Reabrir {monthLabel(month)}</Button>
      </Actions>
    </form>
  )
}
