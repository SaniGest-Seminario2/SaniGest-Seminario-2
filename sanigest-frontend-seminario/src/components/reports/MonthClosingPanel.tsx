import { zodResolver } from '@hookform/resolvers/zod'
import { useState } from 'react'
import { useForm, useWatch } from 'react-hook-form'
import { usePermission } from '@/hooks/company/usePermission'
import { getErrorMessage } from '@/errors/apiError'
import { FormNotice } from '@/components/common/FormNotice'
import { applyServerErrors } from '@/errors/applyServerErrors'
import { useSingleSubmit } from '@/hooks/common/useSingleSubmit'
import { translator } from '@/shared/i18n'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatDateTime } from '@/shared/lib/formatDate'
import { Actions, Alert, Button, DataTable, Modal, Panel, SelectField, Spinner, TextAreaField, type Column } from '@/components/ui'
import { useCloseMonthMutation, useGetMonthClosingQuery, useReopenMonthMutation } from '@/apis/reports/monthClosingApi'
import {
  addMonths, closableMonths, endOfMonth, monthLabel, REASON_MAX, reopenableMonths, reopenSchema, type MonthClosing, type MonthClosingEvent,
} from '@/services/reports/monthClosing'
import styles from './Reports.module.css'
import { CLOSE_MONTH, REOPEN_MONTH, NOTHING_CLOSED, STATE_CHANGED } from '@/constants/reports'

const t = translator('reports')
const common = translator('common')
const doc = translator('documents')
const NOTE = t('closingNote')

const COLUMNS: readonly Column<MonthClosingEvent>[] = [
  { key: 'date', header: doc('date'), render: (closingEvent) => formatDateTime(closingEvent.occurredAt) },
  { key: 'action', header: t('actionHeader'), render: (closingEvent) => (closingEvent.action === 'CLOSED' ? t('closed') : t('reopened')) },
  { key: 'month', header: t('month'), render: (closingEvent) => monthLabel(closingEvent.month) },
  { key: 'reason', header: doc('reason'), render: (closingEvent) => closingEvent.reason ?? '—' },
  { key: 'actor', header: t('user'), render: (closingEvent) => closingEvent.actorName ?? '—' },
]

const options = (months: readonly string[]) => months.map((value) => ({ value, label: monthLabel(value) }))

/** Requires `FINANCE_READ`; closing, `MONTHS_CLOSE`; reopening, `MONTHS_REOPEN`. */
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
          <Button variant="link" onClick={() => void refetch()}>{common('retry')}</Button>
        </Alert>
      )
      : <Spinner />
  }
  const closable = closableMonths(data)
  const reopenable = reopenableMonths(data)
  const closeDialog = () => setDialog(null)
  return (
    <>
      <Panel className={styles.report}>
        <div className={styles.head}>
          <h2>{data.closedThrough === null ? NOTHING_CLOSED : t('closedThrough', { date: formatBusinessDate(data.closedThrough) })}</h2>
          {canReopen && reopenable.length > 0 && <Button variant="secondary" onClick={() => setDialog('reopen')}>{REOPEN_MONTH}</Button>}
          {canClose && closable.length > 0 && <Button onClick={() => setDialog('close')}>{CLOSE_MONTH}</Button>}
        </div>
        {closable.length === 0 && <p>{t('allClosed')}</p>}
        <p className={styles.note}>{NOTE}</p>
      </Panel>
      {data.events.length > 0 && (
        <DataTable caption={t('closingHistory')} columns={COLUMNS} rows={data.events} rowKey={(closingEvent) => `${closingEvent.occurredAt}${closingEvent.month}${closingEvent.action}`} />
      )}
      <Modal open={dialog === 'close'} title={CLOSE_MONTH} onClose={closeDialog} busy={busy}>
        {dialog === 'close' && <CloseForm companyId={companyId} closing={data} months={closable} onBusy={setBusy} onDone={closeDialog} />}
      </Modal>
      <Modal open={dialog === 'reopen'} title={REOPEN_MONTH} onClose={closeDialog} busy={busy}>
        {dialog === 'reopen' && <ReopenForm companyId={companyId} closing={data} months={reopenable} onBusy={setBusy} onDone={closeDialog} />}
      </Modal>
    </>
  )
}

type FormProps = {
  companyId: number
  closing: MonthClosing
  /** The ones that can be chosen; never empty on opening. If someone else gets there first, the query changes them. */
  months: readonly string[]
  onBusy: (busy: boolean) => void
  onDone: () => void
}

function CloseForm({ companyId, closing, months, onBusy, onDone }: FormProps) {
  // The normal case is closing the one after the last closed one; the first time, the last finished one.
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
      <SelectField label={t('month')} options={options(months)} value={month} onChange={(event) => setMonth(event.target.value)} disabled={saving} />
      <p>
        {t('closeText', { date: formatBusinessDate(endOfMonth(month)) })}
      </p>
      <Actions>
        <Button variant="secondary" onClick={onDone} disabled={saving}>{common('cancel')}</Button>
        <Button type="submit" loading={saving} loadingText={t('closing')}>{t('closeNamed', { month: monthLabel(month) })}</Button>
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
      <SelectField label={t('month')} options={options(months)} error={errors.month?.message} disabled={saving} {...register('month')} />
      <p>
        {month < last && `${t('reopenRange', { from: monthLabel(month), to: monthLabel(last) })} `}
        {t('reopenText', { date: formatBusinessDate(endOfMonth(addMonths(month, -1))) })}
      </p>
      <TextAreaField label={doc('reason')} required rows={3} maxLength={REASON_MAX} error={errors.reason?.message} {...register('reason')} />
      <Actions>
        <Button variant="secondary" onClick={onDone} disabled={saving}>{common('cancel')}</Button>
        <Button type="submit" variant="danger" loading={saving} loadingText={t('reopening')}>{t('reopenNamed', { month: monthLabel(month) })}</Button>
      </Actions>
    </form>
  )
}
