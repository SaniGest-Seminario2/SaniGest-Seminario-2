import { useState } from 'react'
import { getErrorMessage } from '@/shared/api'
import { Actions, Alert, Button, Modal, TextAreaField } from '@/shared/ui'
import styles from './platform.module.css'
import { useSetComplimentaryPlanMutation } from './platformApi'
import { REASON_MAX, REASON_MIN, type PlatformCompany, type PlatformCompanyDetail } from './types'

type Props = { company: PlatformCompany; onChange: (detail: PlatformCompanyDetail) => void }

/** Excepción de cobro: la empresa usa siempre Pro sin costo (p. ej. las de los propios dueños de SaniGest). */
export function ComplimentaryPlan({ company, onChange }: Props) {
  const [open, setOpen] = useState(false)
  const grant = !company.complimentary
  const title = grant ? 'Dar Pro sin costo' : 'Quitar Pro sin costo'
  return (
    <>
      <h3 className={styles.heading}>Pro sin costo</h3>
      <p>
        {grant
          ? 'Para excepciones, como tu propia empresa: usa siempre el plan Pro y no se le cobra.'
          : 'Esta empresa usa siempre el plan Pro y no se le cobra.'}
      </p>
      <div className={styles.exception}><Button variant="secondary" onClick={() => setOpen(true)}>{title}</Button></div>
      <Modal open={open} title={title} onClose={() => setOpen(false)}>
        {open && <ReasonForm company={company} grant={grant} onCancel={() => setOpen(false)}
          onDone={(detail) => { setOpen(false); onChange(detail) }} />}
      </Modal>
    </>
  )
}

function ReasonForm({ company, grant, onCancel, onDone }: {
  company: PlatformCompany
  grant: boolean
  onCancel: () => void
  onDone: (detail: PlatformCompanyDetail) => void
}) {
  const [change, { error, isLoading }] = useSetComplimentaryPlanMutation()
  const [reason, setReason] = useState('')
  const valid = reason.trim().length >= REASON_MIN
  async function submit() {
    if (!valid || isLoading) return
    const { data } = await change({ companyId: company.companyId, complimentary: grant, reason: reason.trim() })
    if (data) onDone(data)
  }
  return (
    <form onSubmit={(event) => { event.preventDefault(); void submit() }}>
      {error && <Alert variant="error">{getErrorMessage(error)}</Alert>}
      <p>
        {grant
          ? `${company.name} pasa a Pro ahora mismo, con los límites de ese plan. Se cancelan sus próximos cobros; lo ya pagado no se devuelve.`
          : `${company.name} vuelve a lo que le quedaba de prueba o de periodo pagado. Si ya terminó, tendrá unos días para pagar antes de quedar en solo lectura.`}
      </p>
      <TextAreaField label="Motivo" required rows={2} maxLength={REASON_MAX} value={reason} disabled={isLoading}
        placeholder="Ej.: empresa propia" onChange={(event) => setReason(event.target.value)} />
      <div className={styles.exception}><Actions>
        <Button variant="secondary" onClick={onCancel} disabled={isLoading}>Cancelar</Button>
        <Button type="submit" variant={grant ? 'primary' : 'danger'} loading={isLoading} disabled={!valid}>
          {grant ? 'Dar Pro sin costo' : 'Quitar'}
        </Button>
      </Actions></div>
    </form>
  )
}
