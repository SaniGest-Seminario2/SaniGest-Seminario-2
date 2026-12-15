import { useState, type FormEvent, type Ref } from 'react'
import { useNavigate } from 'react-router'
import { Actions, Button, TextField } from '@/shared/ui'
import { ACCEPT_PATH, parseInvitationLink } from './pendingInvitation'

export const INVALID_LINK = 'El enlace no es válido. Cópialo completo desde el correo.'
export const PROMPT_HINT = 'Abre el enlace del correo o pégalo aquí'

type Props = {
  inputRef?: Ref<HTMLInputElement>
  /** El usuario pulsó "Aceptar" en una invitación de la lista: se explica qué hacer. */
  prompted?: boolean
}

/**
 * Alternativa a abrir el enlace del correo: se pega aquí. La invitación viaja a `/invitations/accept` en el state de
 * React Router, nunca en la URL (el token quedaría en el historial, en logs y en el `Referer`).
 */
export function InvitationLinkInput({ inputRef, prompted = false }: Props) {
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
        ref={inputRef}
        label="Pega el enlace de tu invitación"
        name="invitationLink"
        type="url"
        autoComplete="off"
        spellCheck={false}
        placeholder="http://localhost:3000/invitations/accept?…"
        value={value}
        onChange={(event) => { setValue(event.target.value); setError(undefined) }}
        hint={prompted ? PROMPT_HINT : 'Lo encuentras en el correo de invitación.'}
        error={error}
      />
      <Actions>
        <Button type="submit" variant="secondary">Continuar</Button>
      </Actions>
    </form>
  )
}
