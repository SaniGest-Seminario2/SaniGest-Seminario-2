import { useState, type ReactNode } from 'react'
import { getErrorMessage } from '@/shared/api'
import { addDays, todayIso } from '@/shared/lib/businessDate'
import { formatDate } from '@/shared/lib/formatDate'
import { Actions, Alert, Button, Modal, TextAreaField, TextField } from '@/shared/ui'
import styles from './platform.module.css'
import { useExtendTrialMutation, useSetComplimentaryPlanMutation, useSetSuspensionMutation } from './platformApi'
import { REASON_MAX, REASON_MIN, TRIAL_MAX_DAYS, type PlatformCompany, type PlatformCompanyDetail } from './types'

type Props = { company: PlatformCompany; onChange: (detail: PlatformCompanyDetail) => void }

/** Lo que SaniGest puede cambiar de una empresa. Cada cambio pide un motivo y queda en el registro. */
export function CompanyActions(props: Props) {
  const { company } = props
  const suspended = company.status === 'SUSPENDED'
  return (
    <>
      <h3 className={styles.heading}>Acciones</h3>
      <ul className={styles.companyActions}>
        {!suspended && !company.paid && !company.complimentary && <ExtendTrial {...props} />}
        {!suspended && <ComplimentaryPlan {...props} />}
        <Suspension {...props} suspend={!suspended} />
      </ul>
    </>
  )
}

function ExtendTrial({ company, onChange }: Props) {
  const [extend, { error, isLoading, reset }] = useExtendTrialMutation()
  const today = todayIso()
  const currentEnd = todayIso(new Date(company.periodEnd))
  const min = currentEnd > today ? currentEnd : today
  const max = addDays(today, TRIAL_MAX_DAYS)
  const suggested = addDays(min, 15)
  const [endsOn, setEndsOn] = useState(suggested < max ? suggested : max)
  const valid = endsOn >= min && endsOn <= max
  if (min >= max) return null
  return (
    <Action title="Extender la prueba" text="Le da más días gratis, aunque la prueba ya haya vencido." confirmLabel="Extender"
      error={error && getErrorMessage(error, { 409: 'La empresa ya tiene un plan pagado, usa Pro sin costo o está suspendida.' })}
      loading={isLoading} valid={valid} placeholder="Ej.: necesita más tiempo para probar" onOpen={reset}
      onConfirm={async (reason) => (await extend({ companyId: company.companyId, endsOn, reason })).data} onChange={onChange}>
      <p>La prueba de {company.name} {currentEnd < today ? 'terminó' : 'termina'} el {formatDate(company.periodEnd)}.</p>
      <TextField label="Nueva fecha de fin" type="date" required min={min} max={max} value={endsOn} disabled={isLoading}
        hint={`Hasta el final de ese día; como máximo, ${TRIAL_MAX_DAYS} días desde hoy.`}
        onChange={(event) => setEndsOn(event.target.value)} />
    </Action>
  )
}

/** Excepción de cobro: la empresa usa siempre Pro sin costo (p. ej. las de los propios dueños de SaniGest). */
function ComplimentaryPlan({ company, onChange }: Props) {
  const [change, { error, isLoading, reset }] = useSetComplimentaryPlanMutation()
  const grant = !company.complimentary
  return (
    <Action title={grant ? 'Dar Pro sin costo' : 'Quitar Pro sin costo'} confirmLabel={grant ? 'Dar Pro sin costo' : 'Quitar'}
      text={grant
        ? 'Para excepciones, como tu propia empresa: usa siempre el plan Pro y no se le cobra.'
        : 'Esta empresa usa siempre el plan Pro y no se le cobra.'}
      danger={!grant} error={error && getErrorMessage(error)} loading={isLoading} placeholder="Ej.: empresa propia" onOpen={reset}
      onConfirm={async (reason) => (await change({ companyId: company.companyId, complimentary: grant, reason })).data} onChange={onChange}>
      <p>
        {grant
          ? `${company.name} pasa a Pro ahora mismo, con los límites de ese plan. Se cancelan sus próximos cobros; lo ya pagado no se devuelve.`
          : `${company.name} vuelve a lo que le quedaba de prueba o de periodo pagado. Si ya terminó, tendrá unos días para pagar antes de quedar en solo lectura.`}
      </p>
    </Action>
  )
}

function Suspension({ company, suspend, onChange }: Props & { suspend: boolean }) {
  const [change, { error, isLoading, reset }] = useSetSuspensionMutation()
  return (
    <Action title={suspend ? 'Suspender empresa' : 'Reactivar empresa'} confirmLabel={suspend ? 'Suspender' : 'Reactivar'}
      text={suspend
        ? 'La deja en solo lectura y detiene sus cobros. No se borra nada.'
        : 'Está suspendida: solo puede consultar y exportar sus datos.'}
      danger={suspend} error={error && getErrorMessage(error)} loading={isLoading} onOpen={reset}
      reasonLabel={suspend ? 'Motivo (lo verá la empresa)' : undefined}
      placeholder={suspend ? 'Ej.: uso indebido' : 'Ej.: se resolvió el reclamo'}
      onConfirm={async (reason) => (await change({ companyId: company.companyId, suspended: suspend, reason })).data} onChange={onChange}>
      <p>
        {suspend
          ? `Nadie en ${company.name} podrá registrar nada nuevo ni pagar hasta que la reactives. Sus propietarios y administradores leerán el motivo que escribas.`
          : `${company.name} vuelve a lo que tenía. Si su prueba o su periodo pagado ya terminó, no se le cobra: tendrá unos días para pagar.`}
      </p>
    </Action>
  )
}

type ActionProps = {
  title: string
  text: string
  confirmLabel: string
  placeholder: string
  reasonLabel?: string
  loading: boolean
  error?: string
  danger?: boolean
  /** Además del motivo. */
  valid?: boolean
  children: ReactNode
  /** Olvida el error del intento anterior. */
  onOpen: () => void
  onConfirm: (reason: string) => Promise<PlatformCompanyDetail | undefined>
  onChange: (detail: PlatformCompanyDetail) => void
}

/** Una acción con su botón y el diálogo que explica qué pasará y pide el motivo. */
function Action({ title, text, confirmLabel, placeholder, reasonLabel = 'Motivo', loading, error, danger = false, valid = true, children, onOpen, onConfirm, onChange }: ActionProps) {
  const [open, setOpen] = useState(false)
  const [reason, setReason] = useState('')
  const ready = valid && reason.trim().length >= REASON_MIN
  const close = () => { setOpen(false); setReason('') }
  async function submit() {
    if (!ready || loading) return
    const detail = await onConfirm(reason.trim())
    if (detail) { close(); onChange(detail) }
  }
  return (
    <li>
      <p>{text}</p>
      <Button variant="secondary" onClick={() => { onOpen(); setOpen(true) }}>{title}</Button>
      <Modal open={open} title={title} onClose={close} busy={loading}>
        {open && (
          <form className={styles.dialog} onSubmit={(event) => { event.preventDefault(); void submit() }}>
            {error && <Alert variant="error">{error}</Alert>}
            {children}
            <TextAreaField label={reasonLabel} required rows={2} maxLength={REASON_MAX} value={reason} disabled={loading}
              placeholder={placeholder} onChange={(event) => setReason(event.target.value)} />
            <Actions>
              <Button variant="secondary" onClick={close} disabled={loading}>Cancelar</Button>
              <Button type="submit" variant={danger ? 'danger' : 'primary'} loading={loading} disabled={!ready}>{confirmLabel}</Button>
            </Actions>
          </form>
        )}
      </Modal>
    </li>
  )
}
