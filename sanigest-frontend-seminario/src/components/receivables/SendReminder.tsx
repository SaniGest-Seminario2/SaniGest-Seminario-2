import { useState } from 'react'
import { getErrorMessage, isApiError } from '@/errors/apiError'
import { translator } from '@/shared/i18n'
import { todayIso } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import { Button, CheckboxField, ConfirmDialog } from '@/components/ui'
import { useSendCollectionReminderMutation } from '@/apis/receivables/receivablesApi'
import type { ReceivableDetail, SentReminder } from '@/types/receivables'

const t = translator('receivables')

const SEND_REMINDER = t('sendReminder')
const SENT_TODAY = t('sentToday')

/** Email to the customer reminding them of the payment. One a day per receivable: the server guarantees it. */
export function SendReminder({ receivable: r, companyId, onSent }: {
  receivable: ReceivableDetail
  companyId: number
  onSent: (sent: SentReminder) => void
}) {
  const [open, setOpen] = useState(false)
  const [includeOverdue, setIncludeOverdue] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const [send, { isLoading }] = useSendCollectionReminderMutation()
  const sentToday = r.lastReminderOn === todayIso()

  async function confirm() {
    setError(null)
    try {
      onSent(await send({ companyId, invoiceId: r.invoiceId, includeOverdue }).unwrap())
      setOpen(false)
    } catch (e) {
      const [reason] = isApiError(e) ? Object.values(e.fieldErrors) : []
      setError(reason ?? getErrorMessage(e))
    }
  }

  return (
    <>
      <Button variant="secondary" disabled={sentToday} title={sentToday ? SENT_TODAY : undefined}
        onClick={() => { setError(null); setIncludeOverdue(false); setOpen(true) }}>{SEND_REMINDER}</Button>
      <ConfirmDialog open={open} title={t('reminderTitle')} confirmLabel={t('send')} loading={isLoading} error={error}
        description={<>
          <p>{t('reminderText', { customer: r.customerName, number: r.invoiceNumber, balance: formatMoney(r.balance) })}</p>
          <div style={{ marginBottom: 16 }}>
            <CheckboxField label={t('includeOverdue')} checked={includeOverdue} disabled={isLoading}
              onChange={(e) => setIncludeOverdue(e.target.checked)} />
          </div>
        </>}
        onConfirm={() => void confirm()} onCancel={() => setOpen(false)} />
    </>
  )
}
