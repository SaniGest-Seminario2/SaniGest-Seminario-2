import { useState } from 'react'
import { getErrorMessage, isApiError } from '@/shared/api'
import { Actions, Alert, Button, Modal, SelectField, TextAreaField, TextField } from '@/shared/ui'
import { useVoidFiscalRangeMutation } from './fiscalSequencesApi'
import { isElectronic, SERIES_LABELS, VOID_TYPE_LABELS, type FiscalSequence, type VoidType } from './types'
import styles from './FiscalSequencesTab.module.css'

const REASON_MAX = 500
const VOID_TYPES = [{ value: '', label: 'Elige el de la DGII' }, ...Object.entries(VOID_TYPE_LABELS).map(([value, label]) => ({ value, label }))]

type Props = { companyId: number; sequence: FiscalSequence & { rangeEnd: number }; onSaved: () => void; onClose: () => void }

/** Anula números sin usar del rango. Propone todos los que quedan; el servidor exige que sea por uno de sus extremos. */
export function VoidRangeDialog({ companyId, sequence: s, onSaved, onClose }: Props) {
  const [from, setFrom] = useState(String(s.next))
  const [to, setTo] = useState(String(s.rangeEnd))
  const [reason, setReason] = useState('')
  const [dgiiType, setDgiiType] = useState<VoidType | ''>('')
  const electronic = isElectronic(s.series)
  const [send, { isLoading, error }] = useVoidFiscalRangeMutation()
  const fields = isApiError(error) ? error.fieldErrors : {}

  const submit = async () => {
    const body = { from: Number(from), to: Number(to), reason: reason.trim(), ...(!electronic && { dgiiType }) }
    const { data } = await send({ companyId, series: s.series, body })
    if (data) onSaved()
  }

  return (
    <Modal open title={`Anular números ${s.series} · ${SERIES_LABELS[s.series]}`} onClose={onClose} busy={isLoading}>
      <form className={styles.form} onSubmit={(event) => { event.preventDefault(); void submit() }}>
        <Alert variant="info">
          Los números anulados no se podrán usar nunca. {electronic
            ? 'Se comunica a la DGII.' : 'Irán en el formato 608 de este mes (Reportes, 608).'}
        </Alert>
        {error && Object.keys(fields).length === 0 && <Alert variant="error">{getErrorMessage(error)}</Alert>}
        <TextField label="Desde" type="number" min={s.next} max={s.rangeEnd} step={1} required value={from} error={fields.from}
          hint={`Sin usar: del ${s.next} al ${s.rangeEnd}.`} onChange={(event) => setFrom(event.target.value)} />
        <TextField label="Hasta" type="number" min={Number(from) || s.next} max={s.rangeEnd} step={1} required value={to} error={fields.to}
          onChange={(event) => setTo(event.target.value)} />
        {!electronic && (
          <SelectField label="Tipo de anulación" required options={VOID_TYPES} value={dgiiType} error={fields.dgiiType}
            onChange={(event) => setDgiiType(event.target.value as VoidType | '')} />
        )}
        <TextAreaField label="Motivo" required maxLength={REASON_MAX} rows={2} value={reason} error={fields.reason}
          placeholder="Ej.: el rango venció" onChange={(event) => setReason(event.target.value)} />
        <Actions>
          <Button variant="secondary" onClick={onClose} disabled={isLoading}>Cancelar</Button>
          <Button type="submit" variant="danger" loading={isLoading}>Anular números</Button>
        </Actions>
      </form>
    </Modal>
  )
}
