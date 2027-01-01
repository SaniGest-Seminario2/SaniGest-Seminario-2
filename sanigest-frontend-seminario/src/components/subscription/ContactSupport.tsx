import { useState } from 'react'
import { useGetMeQuery } from '@/apis/session/sessionApi'
import { getErrorMessage } from '@/errors/apiError'
import { translator } from '@/shared/i18n'
import { Actions, Alert, Button, Modal, TextAreaField } from '@/components/ui'
import { useContactSupportMutation } from '@/apis/subscription/subscriptionApi'
import styles from './subscription.module.css'

const t = translator('subscription')
const common = translator('common')

const MESSAGE_MIN = 10
const MESSAGE_MAX = 1000

/** Button and form to write to SaniGest, which replies to the email of whoever writes. */
export function ContactSupport({ companyId }: { companyId: number }) {
  const { data: me } = useGetMeQuery()
  const [send, { error, isLoading, isSuccess, reset }] = useContactSupportMutation()
  const [open, setOpen] = useState(false)
  const [message, setMessage] = useState('')
  const valid = message.trim().length >= MESSAGE_MIN
  const answer = t('replyTo', { email: me?.email ?? t('yourEmail') })
  async function submit() {
    if (!valid || isLoading) return
    const result = await send({ companyId, message: message.trim() })
    if (!result.error) { setOpen(false); setMessage('') }
  }
  return (
    <>
      {isSuccess
        ? <p className={styles.bannerText} role="status">{t('messageSent')} {answer}</p>
        : <Button variant="secondary" onClick={() => { reset(); setOpen(true) }}>{t('contact')}</Button>}
      <Modal open={open} title={t('contact')} onClose={() => setOpen(false)} busy={isLoading}>
        <form className={styles.contact} onSubmit={(event) => { event.preventDefault(); void submit() }}>
          {error && <Alert variant="error">{getErrorMessage(error)}</Alert>}
          <p>{t('tellUs')} {answer}</p>
          <TextAreaField label={t('message')} required rows={5} maxLength={MESSAGE_MAX} value={message} disabled={isLoading}
            onChange={(event) => setMessage(event.target.value)} />
          <Actions>
            <Button variant="secondary" onClick={() => setOpen(false)} disabled={isLoading}>{common('cancel')}</Button>
            <Button type="submit" loading={isLoading} disabled={!valid}>{t('send')}</Button>
          </Actions>
        </form>
      </Modal>
    </>
  )
}
