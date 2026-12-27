import { useState } from 'react'
import { getErrorMessage } from '@/shared/api'
import { FormNotice } from '@/shared/components/FormNotice'
import { useSingleSubmit } from '@/shared/hooks/useSingleSubmit'
import { formatBusinessDate, todayIso } from '@/shared/lib/businessDate'
import { Actions, Alert, Button, Modal, TextField } from '@/shared/ui'
import { useMarkTaxFilingMutation } from './api/taxFilingsApi'
import { monthLabel } from './model/monthClosing'
import { firstFilingDay, FORM_LABELS, type TaxForm } from './model/taxFilings'
import type { TaxReportParams } from './model/taxReport'
import styles from './Reports.module.css'

export const MARK_FILED = 'Marcar como presentado'
export const FILING_CHANGED = 'Alguien lo cambió mientras tanto. Cierra este cuadro y revisa el estado actual.'

type Props = TaxReportParams & {
  form: TaxForm
  /** Solo donde se ven varias empresas a la vez. */
  companyName?: string
  onClose: () => void
}

/** Se monta al abrirlo. Requiere `REPORTS_EXPORT`. */
export function MarkFiledDialog({ companyId, month, form, companyName, onClose }: Props) {
  const today = todayIso()
  const first = firstFilingDay(month)
  const [filedOn, setFiledOn] = useState(today)
  const [error, setError] = useState<string | undefined>()
  const [notice, setNotice] = useState<string | null>(null)
  const [mark] = useMarkTaxFilingMutation()
  const [submit, saving] = useSingleSubmit(async (date: string) => {
    if (date < first || date > today) {
      setError(`Debe estar entre el ${formatBusinessDate(first)} y hoy`)
      return
    }
    setError(undefined)
    const { error: failure } = await mark({ companyId, month, form, filedOn: date })
    if (failure) setNotice(getErrorMessage(failure, { 409: FILING_CHANGED }))
    else onClose()
  })
  return (
    <Modal open title={MARK_FILED} onClose={onClose} busy={saving}>
      <form onSubmit={(event) => { event.preventDefault(); void submit(filedOn) }} noValidate className={styles.form}>
        <FormNotice>{notice && <Alert variant="error">{notice}</Alert>}</FormNotice>
        <p>
          {FORM_LABELS[form]} de {monthLabel(month)}{companyName && <> de <strong>{companyName}</strong></>}. Hazlo después de enviarlo en la Oficina Virtual: SaniGest
          solo lo anota y no envía nada a la DGII.
        </p>
        <TextField label="Fecha en que se presentó" type="date" required min={first} max={today} value={filedOn} error={error} disabled={saving}
          onChange={(event) => setFiledOn(event.target.value)} />
        <Actions>
          <Button variant="secondary" onClick={onClose} disabled={saving}>Cancelar</Button>
          <Button type="submit" loading={saving} loadingText="Guardando…">Guardar</Button>
        </Actions>
      </form>
    </Modal>
  )
}
