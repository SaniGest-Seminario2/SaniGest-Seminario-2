import type { MembershipBody } from './types'

export type MemberDisplay = {
  /** Texto principal. */
  name: string
  /** Texto secundario (correo), si lo hay. */
  secondary: string | null
  /** Para un `title`: el UUID completo cuando el nombre lo abrevia. */
  title: string | null
}

/**
 * Cómo mostrar a un miembro. Hoy el backend solo envía el `userId`; cuando agregue nombre y correo (ticket pendiente),
 * esta función los usará sin cambiar las pantallas.
 */
export function memberDisplayName(member: Pick<MembershipBody, 'userId' | 'firstName' | 'lastName' | 'email'>,
  currentUserId: string | null | undefined): MemberDisplay {
  const fullName = [member.firstName, member.lastName].map((part) => part?.trim()).filter(Boolean).join(' ')
  const email = member.email?.trim() || null
  const isMe = currentUserId !== null && currentUserId !== undefined && currentUserId === member.userId
  if (fullName) return { name: isMe ? `${fullName} (tú)` : fullName, secondary: email, title: null }
  if (email) return { name: isMe ? `${email} (tú)` : email, secondary: null, title: null }
  if (isMe) return { name: 'Tú', secondary: null, title: member.userId }
  return { name: `Miembro · ${member.userId.slice(0, 8)}`, secondary: null, title: member.userId }
}
