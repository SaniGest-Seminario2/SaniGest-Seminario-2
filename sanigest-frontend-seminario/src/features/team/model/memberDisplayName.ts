import { translator } from '@/shared/i18n'
import type { MembershipBody } from './types'

const t = translator('team')

export type MemberDisplay = {
  /** Texto principal. */
  name: string
  /** Texto secundario (correo), si lo hay. */
  secondary: string | null
  /** Para un `title`: el UUID completo cuando el nombre lo abrevia. */
  title: string | null
}

/**
 * Cómo mostrar a un miembro. El listado trae nombre y correo; otras respuestas (detalle, cambio de rol) o un fallo del
 * servicio de usuarios solo traen el `userId`, y entonces se muestra una forma abreviada.
 */
export function memberDisplayName(member: Pick<MembershipBody, 'userId' | 'firstName' | 'lastName' | 'email'>,
  currentUserId: string | null | undefined): MemberDisplay {
  const fullName = [member.firstName, member.lastName].map((part) => part?.trim()).filter(Boolean).join(' ')
  const email = member.email?.trim() || null
  const isMe = currentUserId !== null && currentUserId !== undefined && currentUserId === member.userId
  if (fullName) return { name: isMe ? t('nameYou', { name: fullName }) : fullName, secondary: email, title: null }
  if (email) return { name: isMe ? t('nameYou', { name: email }) : email, secondary: null, title: null }
  if (isMe) return { name: t('you'), secondary: null, title: member.userId }
  return { name: t('memberId', { id: member.userId.slice(0, 8) }), secondary: null, title: member.userId }
}
