import { useState } from 'react'
import { getErrorMessage, isApiError } from '@/errors/apiError'
import { translator } from '@/shared/i18n'
import { Actions, Alert, Button, CheckboxField, Modal } from '@/components/ui'
import { useGetReminderScheduleQuery, useUpdateReminderScheduleMutation } from '@/apis/receivables/receivablesApi'
import { REMINDER_DAYS, type ReminderDay, type ReminderSchedule } from '@/types/receivables'

const t = translator('receivables')
const common = translator('common')

const AUTOMATIC_REMINDERS = t('automaticReminders')
const NOT_INCLUDED = t('remindersNotIncluded')
const LABELS: Readonly<Record<ReminderDay, string>> = {
  [-3]: t('daysBefore', { count: 3 }), 0: t('dueDay'), 3: t('daysAfter', { count: 3 }), 7: t('daysAfter', { count: 7 }),
  15: t('daysAfter', { count: 15 }), 30: t('daysAfter', { count: 30 }),
}

/** On which days payment is reminded by email without anyone asking for it. It is a setting for the whole company. */
export function AutomaticReminders({ companyId, onSaved }: { companyId: number; onSaved: (message: string) => void }) {
  const [open, setOpen] = useState(false)
  const [busy, setBusy] = useState(false)
  return (
    <>
      <Button variant="secondary" onClick={() => setOpen(true)}>{AUTOMATIC_REMINDERS}</Button>
      <Modal open={open} title={AUTOMATIC_REMINDERS} onClose={() => setOpen(false)} busy={busy}>
        <ReminderScheduleForm companyId={companyId} onBusy={setBusy} onClose={() => setOpen(false)}
          onSaved={(message) => { setOpen(false); onSaved(message) }} />
      </Modal>
    </>
  )
}

type ScheduleProps = { companyId: number; onBusy: (busy: boolean) => void; onClose: () => void; onSaved: (message: string) => void }

function ReminderScheduleForm(props: ScheduleProps) {
  const { data, error, isFetching, refetch } = useGetReminderScheduleQuery({ companyId: props.companyId }, { refetchOnMountOrArgChange: true })
  if (isFetching) return <p role="status">{common('loading')}</p>
  if (error || !data) {
    return (
      <>
        <Alert variant="error">{getErrorMessage(error)}</Alert>
        <Actions><Button variant="secondary" onClick={() => void refetch()}>{common('retry')}</Button></Actions>
      </>
    )
  }
  return <ScheduleForm {...props} schedule={data} />
}

function ScheduleForm({ companyId, schedule, onBusy, onClose, onSaved }: ScheduleProps & { schedule: ReminderSchedule }) {
  const [days, setDays] = useState<readonly ReminderDay[]>(schedule.days)
  const [error, setError] = useState<string | null>(null)
  const [update, { isLoading }] = useUpdateReminderScheduleMutation()
  const unchanged = days.length === schedule.days.length && days.every((day) => schedule.days.includes(day))

  async function save() {
    setError(null)
    onBusy(true)
    try {
      const saved = await update({ companyId, days: REMINDER_DAYS.filter((day) => days.includes(day)) }).unwrap()
      onBusy(false)
      onSaved(saved.days.length > 0 ? t('remindersSaved') : t('remindersOff'))
    } catch (error) {
      onBusy(false)
      const [reason] = isApiError(error) ? Object.values(error.fieldErrors) : []
      setError(reason ?? getErrorMessage(error))
    }
  }

  return (
    <form noValidate onSubmit={(event) => { event.preventDefault(); void save() }}>
      {!schedule.included && <Alert>{NOT_INCLUDED}</Alert>}
      {error && <Alert variant="error">{error}</Alert>}
      <p>{t('remindersIntro')}</p>
      <fieldset style={{ border: 0, margin: '16px 0', padding: 0 }} aria-label={t('remindersWhen')}>
        {REMINDER_DAYS.map((day) => (
          // Without the plan they can only be removed.
          <CheckboxField key={day} label={LABELS[day]} checked={days.includes(day)}
            disabled={isLoading || (!schedule.included && !days.includes(day))}
            onChange={(event) => setDays(event.target.checked ? [...days, day] : days.filter((selectedDay) => selectedDay !== day))} />
        ))}
      </fieldset>
      {schedule.days.length === 0 && schedule.included && <p>{t('remindersStart')}</p>}
      <Actions>
        <Button variant="secondary" onClick={onClose} disabled={isLoading}>{common('cancel')}</Button>
        <Button type="submit" loading={isLoading} disabled={unchanged}>{common('save')}</Button>
      </Actions>
    </form>
  )
}
