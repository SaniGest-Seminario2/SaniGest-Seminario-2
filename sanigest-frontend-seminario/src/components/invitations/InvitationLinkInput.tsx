import { useState, type FormEvent } from 'react'
import { useNavigate } from 'react-router'
import { translator } from '@/shared/i18n'
import { Actions, Button, TextField } from '@/components/ui'
import { ACCEPT_PATH, parseInvitationLink } from '@/services/invitations/pendingInvitation'

const t = translator('onboarding')

const LINK_EXAMPLE = 'http://localhost:3000/invitations/accept#…'
const INVALID_LINK = t('pastedInvalid')

/**
 * Alternative to opening the email's link: it is pasted here. The invitation travels to `/invitations/accept` in
 * React Router's state, never in the URL (the token would stay in the history, in logs and in the `Referer`).
 */
export function InvitationLinkInput() {
  const navigate = useNavigate()
  const [value, setValue] = useState('')
  const [error, setError] = useState<string | undefined>()

  function onSubmit(event: FormEvent) {
    event.preventDefault()
    const invitation = parseInvitationLink(value)
    if (invitation === null) {
      setError(INVALID_LINK)
      return
    }
    navigate(ACCEPT_PATH, { state: { invitation } })
  }

  return (
    <form onSubmit={onSubmit} noValidate>
      <TextField
        label={t('pasteLink')}
        name="invitationLink"
        type="url"
        autoComplete="off"
        spellCheck={false}
        placeholder={LINK_EXAMPLE}
        value={value}
        onChange={(event) => { setValue(event.target.value); setError(undefined) }}
        hint={t('pasteHint')}
        error={error}
      />
      <Actions>
        <Button type="submit" variant="secondary">{t('continue')}</Button>
      </Actions>
    </form>
  )
}
