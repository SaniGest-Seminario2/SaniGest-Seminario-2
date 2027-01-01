import { useState } from 'react'
import { getErrorMessage, isApiError } from '@/errors/apiError'
import { translator } from '@/shared/i18n'
import { todayIso } from '@/shared/lib/businessDate'
import { Actions, Alert, Button, Modal, TextField } from '@/components/ui'
import { useSetFiscalSequenceMutation } from '@/apis/fiscal-sequences/fiscalSequencesApi'
import { canVoid, isElectronic, SERIES_LABELS, type FiscalSequence } from '@/types/fiscalSequences'
import styles from './FiscalSequencesTab.module.css'

const t = translator('sequences')
const common = translator('common')

type Props = { companyId: number; sequence: FiscalSequence; onSaved: () => void; onClose: () => void }

/** Range the DGII authorized for a series. The server prevents repeating an already issued number. */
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
    <Modal open title={t('rangeTitle', { series: sequence.series, name: SERIES_LABELS[sequence.series] })} onClose={onClose} busy={isLoading}>
      <form className={styles.form} onSubmit={(event) => { event.preventDefault(); void submit() }}>
        <p>{t('copyNumbers')}</p>
        {canVoid(sequence) && (
          <Alert variant="info">
            {t('stillUnused', { from: sequence.next, to: sequence.rangeEnd })}
          </Alert>
        )}
        {error && Object.keys(fields).length === 0 && <Alert variant="error">{getErrorMessage(error)}</Alert>}
        <TextField label={common('from')} type="number" min={1} max={max} step={1} required value={from} error={fields.from}
          onChange={(event) => setFrom(event.target.value)} />
        <TextField label={t('last')} type="number" min={Number(from) || 1} max={max} step={1} required value={to} error={fields.to}
          onChange={(event) => setTo(event.target.value)} />
        <TextField label={t('expires')} type="date" min={todayIso()} value={expiresOn} error={fields.expiresOn}
          hint={t('noExpiryHint')} onChange={(event) => setExpiresOn(event.target.value)} />
        <Actions>
          <Button variant="secondary" onClick={onClose} disabled={isLoading}>{common('cancel')}</Button>
          <Button type="submit" loading={isLoading}>{t('saveRange')}</Button>
        </Actions>
      </form>
    </Modal>
  )
}
