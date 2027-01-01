import { useState } from 'react'
import { getErrorMessage, isApiError } from '@/errors/apiError'
import { translator } from '@/shared/i18n'
import { Actions, Alert, Button, Modal, SelectField, TextAreaField, TextField } from '@/components/ui'
import { useVoidFiscalRangeMutation } from '@/apis/fiscal-sequences/fiscalSequencesApi'
import { isElectronic, SERIES_LABELS, VOID_TYPE_LABELS, type FiscalSequence, type VoidType } from '@/types/fiscalSequences'
import styles from './FiscalSequencesTab.module.css'

const t = translator('sequences')
const common = translator('common')
const doc = translator('documents')

const REASON_MAX = 500
const VOID_TYPES = [{ value: '', label: t('chooseType') }, ...Object.entries(VOID_TYPE_LABELS).map(([value, label]) => ({ value, label }))]

type Props = { companyId: number; sequence: FiscalSequence & { rangeEnd: number }; onSaved: () => void; onClose: () => void }

/** Voids unused numbers of the range. It proposes all the ones left; the server requires them to be at one of its ends. */
export function VoidRangeDialog({ companyId, sequence, onSaved, onClose }: Props) {
  const [from, setFrom] = useState(String(sequence.next))
  const [to, setTo] = useState(String(sequence.rangeEnd))
  const [reason, setReason] = useState('')
  const [dgiiType, setDgiiType] = useState<VoidType | ''>('')
  const electronic = isElectronic(sequence.series)
  const [send, { isLoading, error }] = useVoidFiscalRangeMutation()
  const fields = isApiError(error) ? error.fieldErrors : {}

  const submit = async () => {
    const body = { from: Number(from), to: Number(to), reason: reason.trim(), ...(!electronic && { dgiiType }) }
    const { data } = await send({ companyId, series: sequence.series, body })
    if (data) onSaved()
  }

  return (
    <Modal open title={t('voidTitle', { series: sequence.series, name: SERIES_LABELS[sequence.series] })} onClose={onClose} busy={isLoading}>
      <form className={styles.form} onSubmit={(event) => { event.preventDefault(); void submit() }}>
        <Alert variant="info">
          {electronic ? t('voidElectronic') : t('voidTraditional')}
        </Alert>
        {error && Object.keys(fields).length === 0 && <Alert variant="error">{getErrorMessage(error)}</Alert>}
        <TextField label={common('from')} type="number" min={sequence.next} max={sequence.rangeEnd} step={1} required value={from} error={fields.from}
          hint={t('unusedHint', { from: sequence.next, to: sequence.rangeEnd })} onChange={(event) => setFrom(event.target.value)} />
        <TextField label={t('last')} type="number" min={Number(from) || sequence.next} max={sequence.rangeEnd} step={1} required value={to} error={fields.to}
          onChange={(event) => setTo(event.target.value)} />
        {!electronic && (
          <SelectField label={t('voidType')} required options={VOID_TYPES} value={dgiiType} error={fields.dgiiType}
            onChange={(event) => setDgiiType(event.target.value as VoidType | '')} />
        )}
        <TextAreaField label={doc('reason')} required maxLength={REASON_MAX} rows={2} value={reason} error={fields.reason}
          placeholder={t('reasonExample')} onChange={(event) => setReason(event.target.value)} />
        <Actions>
          <Button variant="secondary" onClick={onClose} disabled={isLoading}>{common('cancel')}</Button>
          <Button type="submit" variant="danger" loading={isLoading}>{t('voidNumbers')}</Button>
        </Actions>
      </form>
    </Modal>
  )
}
