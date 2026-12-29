import { useState, type FormEvent } from 'react'
import { useNavigate } from 'react-router'
import { translator } from '@/shared/i18n'
import { Actions, Button, TextField } from '@/shared/ui'
import { ACCEPT_PATH, parseInvitationLink } from './pendingInvitation'

const t = translator('onboarding')

const LINK_EXAMPLE = 'http://localhost:3000/invitations/accept#…'
const INVALID_LINK = t('pastedInvalid')

/**
 * Alternativa a abrir el enlace del correo: se pega aquí. La invitación viaja a `/invitations/accept` en el state de
 * React Router, nunca en la URL (el token quedaría en el historial, en logs y en el `Referer`).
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
