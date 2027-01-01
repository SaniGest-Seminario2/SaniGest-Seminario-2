import { translator } from '@/shared/i18n'
import type { MembershipBody } from '@/types/team'

const t = translator('team')

export type MemberDisplay = {
  /** Main text. */
  name: string
  /** Secondary text (email), if there is any. */
  secondary: string | null
  /** For a `title`: the full UUID when the name abbreviates it. */
  title: string | null
}

/**
 * How to show a member. The list carries name and email; other responses (detail, role change) or a failure of the
 * user service only carry the `userId`, and then an abbreviated form is shown.
 */
export function memberDisplayName(member: Pick<MembershipBody, 'userId'> & Partial<Pick<MembershipBody, 'firstName' | 'lastName' | 'email'>>,
  currentUserId: string | null | undefined): MemberDisplay {
  const fullName = [member.firstName, member.lastName].map((part) => part?.trim()).filter(Boolean).join(' ')
  const email = member.email?.trim() || null
  const isMe = currentUserId !== null && currentUserId !== undefined && currentUserId === member.userId
  if (fullName) return { name: isMe ? t('nameYou', { name: fullName }) : fullName, secondary: email, title: null }
  if (email) return { name: isMe ? t('nameYou', { name: email }) : email, secondary: null, title: null }
  if (isMe) return { name: t('you'), secondary: null, title: member.userId }
  return { name: t('memberId', { id: member.userId.slice(0, 8) }), secondary: null, title: member.userId }
}
