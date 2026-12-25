import { useState } from 'react'
import { getErrorMessage, isApiError } from '@/shared/api'
import { todayIso } from '@/shared/lib/businessDate'
import { Actions, Alert, Button, Modal, TextField } from '@/shared/ui'
import { useSetFiscalSequenceMutation } from './fiscalSequencesApi'
import { canVoid, isElectronic, SERIES_LABELS, type FiscalSequence } from './types'
import styles from './FiscalSequencesTab.module.css'

type Props = { companyId: number; sequence: FiscalSequence; onSaved: () => void; onClose: () => void }

/** Rango que autorizó la DGII para una serie. El servidor impide repetir un número ya emitido. */
export function SequenceRangeDialog({ companyId, sequence, onSaved, onClose }: Props) {
  const [from, setFrom] = useState(String(sequence.next))
  const [to, setTo] = useState(sequence.rangeEnd === null ? '' : String(sequence.rangeEnd))
  const [expiresOn, setExpiresOn] = useState(sequence.expiresOn ?? '')
  const [save, { isLoading, error }] = useSetFiscalSequenceMutation()
  const fields = isApiError(error) ? error.fieldErrors : {}
  const max = isElectronic(sequence.series) ? 9_999_999_999 : 99_999_999

  const submit = async () => {
    const range = { from: Number(from), to: Number(to), ...(expiresOn && { expiresOn }) }
    const { data } = await save({ companyId, series: sequence.series, range })
    if (data) onSaved()
  }

  return (
    <Modal open title={`Rango ${sequence.series} · ${SERIES_LABELS[sequence.series]}`} onClose={onClose} busy={isLoading}>
      <form className={styles.form} onSubmit={(event) => { event.preventDefault(); void submit() }}>
        <p>Copia los números de la autorización de la DGII, sin la serie.</p>
        {canVoid(sequence) && (
          <Alert variant="info">
            Si no vas a usar los que quedan (del {sequence.next} al {sequence.rangeEnd}), anúlalos antes: al cargar otro rango ya no se puede.
          </Alert>
        )}
        {error && Object.keys(fields).length === 0 && <Alert variant="error">{getErrorMessage(error)}</Alert>}
        <TextField label="Desde" type="number" min={1} max={max} step={1} required value={from} error={fields.from}
          onChange={(event) => setFrom(event.target.value)} />
        <TextField label="Hasta" type="number" min={Number(from) || 1} max={max} step={1} required value={to} error={fields.to}
          onChange={(event) => setTo(event.target.value)} />
        <TextField label="Vence" type="date" min={todayIso()} value={expiresOn} error={fields.expiresOn}
          hint="Vacío si la autorización no tiene vencimiento" onChange={(event) => setExpiresOn(event.target.value)} />
        <Actions>
          <Button variant="secondary" onClick={onClose} disabled={isLoading}>Cancelar</Button>
          <Button type="submit" loading={isLoading}>Guardar rango</Button>
        </Actions>
      </form>
    </Modal>
  )
}
