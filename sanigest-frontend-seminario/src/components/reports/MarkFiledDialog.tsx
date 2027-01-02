import { useState } from 'react'
import { StrongText } from '@/components/common/StrongText'
import { getErrorMessage } from '@/errors/apiError'
import { FormNotice } from '@/components/common/FormNotice'
import { useSingleSubmit } from '@/hooks/common/useSingleSubmit'
import { translator } from '@/shared/i18n'
import { formatBusinessDate, todayIso } from '@/shared/lib/businessDate'
import { Actions, Alert, Button, Modal, TextField } from '@/components/ui'
import { useMarkTaxFilingMutation } from '@/apis/reports/taxFilingsApi'
import { monthLabel } from '@/services/reports/monthClosing'
import { firstFilingDay, FORM_LABELS, type TaxForm } from '@/services/reports/taxFilings'
import type { TaxReportParams } from '@/services/reports/taxReport'
import styles from './Reports.module.css'
import { MARK_FILED, FILING_CHANGED } from '@/constants/reports'

const t = translator('reports')
const common = translator('common')

type Props = TaxReportParams & {
  form: TaxForm
  /** Only where several companies are seen at once. */
  companyName?: string
  onClose: () => void
}

/** It is mounted on opening. It requires `REPORTS_EXPORT`. */
export function MarkFiledDialog({ companyId, month, form, companyName, onClose }: Props) {
  const today = todayIso()
  const first = firstFilingDay(month)
  const [filedOn, setFiledOn] = useState(today)
  const [error, setError] = useState<string | undefined>()
  const [notice, setNotice] = useState<string | null>(null)
  const [mark] = useMarkTaxFilingMutation()
  const [submit, saving] = useSingleSubmit(async (date: string) => {
    if (date < first || date > today) {
      setError(t('filedBetween', { date: formatBusinessDate(first) }))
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
          {companyName
            ? <StrongText>{t('markTextFor', { form: FORM_LABELS[form], month: monthLabel(month), company: companyName })}</StrongText>
            : t('markText', { form: FORM_LABELS[form], month: monthLabel(month) })}
        </p>
        <TextField label={t('filedDate')} type="date" required min={first} max={today} value={filedOn} error={error} disabled={saving}
          onChange={(event) => setFiledOn(event.target.value)} />
        <Actions>
          <Button variant="secondary" onClick={onClose} disabled={saving}>{common('cancel')}</Button>
          <Button type="submit" loading={saving} loadingText={common('saving')}>{common('save')}</Button>
        </Actions>
      </form>
    </Modal>
  )
}
