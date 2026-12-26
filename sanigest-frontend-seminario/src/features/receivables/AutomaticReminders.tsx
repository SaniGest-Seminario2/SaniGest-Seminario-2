import { useState } from 'react'
import { getErrorMessage, isApiError } from '@/shared/api'
import { Actions, Alert, Button, CheckboxField, Modal } from '@/shared/ui'
import { useGetReminderScheduleQuery, useUpdateReminderScheduleMutation } from './api/receivablesApi'
import { REMINDER_DAYS, type ReminderDay, type ReminderSchedule } from './model/types'

const AUTOMATIC_REMINDERS = 'Recordatorios automáticos'
const NOT_INCLUDED = 'Los recordatorios de cobro por correo son del plan Pro.'
const LABELS: Readonly<Record<ReminderDay, string>> = {
  [-3]: '3 días antes de vencer', 0: 'El día que vence', 3: '3 días después', 7: '7 días después', 15: '15 días después', 30: '30 días después',
}

/** Qué días se recuerda el pago por correo sin que nadie lo pida. Es una configuración de toda la empresa. */
export function AutomaticReminders({ companyId, onSaved }: { companyId: number; onSaved: (message: string) => void }) {
  const [open, setOpen] = useState(false)
  const [busy, setBusy] = useState(false)
  return (
    <>
      <Button variant="secondary" onClick={() => setOpen(true)}>{AUTOMATIC_REMINDERS}</Button>
      <Modal open={open} title={AUTOMATIC_REMINDERS} onClose={() => setOpen(false)} busy={busy}>
        <Schedule companyId={companyId} onBusy={setBusy} onClose={() => setOpen(false)}
          onSaved={(message) => { setOpen(false); onSaved(message) }} />
      </Modal>
    </>
  )
}

type ScheduleProps = { companyId: number; onBusy: (busy: boolean) => void; onClose: () => void; onSaved: (message: string) => void }

function Schedule(props: ScheduleProps) {
  const { data, error, isFetching, refetch } = useGetReminderScheduleQuery({ companyId: props.companyId }, { refetchOnMountOrArgChange: true })
  if (isFetching) return <p role="status">Cargando…</p>
  if (error || !data) {
    return (
      <>
        <Alert variant="error">{getErrorMessage(error)}</Alert>
        <Actions><Button variant="secondary" onClick={() => void refetch()}>Reintentar</Button></Actions>
      </>
    )
  }
  return <ScheduleForm {...props} schedule={data} />
}

function ScheduleForm({ companyId, schedule, onBusy, onClose, onSaved }: ScheduleProps & { schedule: ReminderSchedule }) {
  const [days, setDays] = useState<readonly ReminderDay[]>(schedule.days)
  const [error, setError] = useState<string | null>(null)
  const [update, { isLoading }] = useUpdateReminderScheduleMutation()
  const unchanged = days.length === schedule.days.length && days.every((d) => schedule.days.includes(d))

  async function save() {
    setError(null)
    onBusy(true)
    try {
      const saved = await update({ companyId, days: REMINDER_DAYS.filter((d) => days.includes(d)) }).unwrap()
      onBusy(false)
      onSaved(saved.days.length > 0 ? 'Recordatorios automáticos guardados' : 'Recordatorios automáticos desactivados')
    } catch (e) {
      onBusy(false)
      const [reason] = isApiError(e) ? Object.values(e.fieldErrors) : []
      setError(reason ?? getErrorMessage(e))
    }
  }

  return (
    <form noValidate onSubmit={(event) => { event.preventDefault(); void save() }}>
      {!schedule.included && <Alert>{NOT_INCLUDED}</Alert>}
      {error && <Alert variant="error">{error}</Alert>}
      <p>Elige cuándo recordar el pago por correo. Cada cliente recibe un solo correo al día, a partir de las 8:00 a. m., con las cuentas a las que les toca.</p>
      <fieldset style={{ border: 0, margin: '16px 0', padding: 0 }} aria-label="Cuándo enviarlos">
        {REMINDER_DAYS.map((day) => (
          // Sin el plan solo se pueden quitar.
          <CheckboxField key={day} label={LABELS[day]} checked={days.includes(day)}
            disabled={isLoading || (!schedule.included && !days.includes(day))}
            onChange={(e) => setDays(e.target.checked ? [...days, day] : days.filter((d) => d !== day))} />
        ))}
      </fieldset>
      {schedule.days.length === 0 && schedule.included && <p>Empiezan al día siguiente de guardarlos.</p>}
      <Actions>
        <Button variant="secondary" onClick={onClose} disabled={isLoading}>Cancelar</Button>
        <Button type="submit" loading={isLoading} disabled={unchanged}>Guardar</Button>
      </Actions>
    </form>
  )
}
