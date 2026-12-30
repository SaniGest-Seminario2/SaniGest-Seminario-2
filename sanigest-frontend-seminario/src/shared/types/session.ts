import { translator } from '@/shared/i18n'

const t = translator('common')

/** Types of the gateway's REST contract (see the backend's docs/api-reference.md). */

export type Role = 'OWNER' | 'ADMIN' | 'BILLER' | 'CASHIER' | 'SELLER' | 'PURCHASING_MANAGER' | 'ACCOUNTANT' | 'VIEWER'

export type MembershipStatus = 'ACTIVE' | 'SUSPENDED' | 'INACTIVE'

export type UserBody = {
  id: string
  firstName: string
  lastName: string
  email: string
  phone: string | null
  avatarUrl: string | null
  emailVerified: boolean
  /** `es-DO` or `en-US`; empty if they have not chosen a language yet. */
  locale: string
  timezone: string
  status: 'PENDING_VERIFICATION' | 'ACTIVE' | 'SUSPENDED' | 'DEACTIVATED'
  createdAt: string | null
  updatedAt: string | null
}

export type MyCompanyBody = {
  companyId: number
  companyName: string
  membershipId: string
  role: Role
  membershipStatus: MembershipStatus
  joinedAt: string | null
}

export type MyInvitationBody = {
  invitationId: string
  companyId: number
  companyName: string
  role: Role
  createdAt: string | null
  expiresAt: string | null
}

/** Indicative for the UI: the backend is still the authority. */
export type EffectivePermissionsBody = {
  companyId: number
  membershipId: string
  role: Role
  permissions: string[]
  /** The subscription expired: `permissions` no longer includes the writes. */
  readOnly?: boolean
}

export const ROLE_LABELS: Readonly<Record<Role, string>> = {
  OWNER: t('roleOwner'),
  ADMIN: t('roleAdmin'),
  BILLER: t('roleBiller'),
  CASHIER: t('roleCashier'),
  SELLER: t('roleSeller'),
  PURCHASING_MANAGER: t('rolePurchasingManager'),
  ACCOUNTANT: t('roleAccountant'),
  VIEWER: t('roleViewer'),
}

export type InvitationStatus = 'PENDING' | 'ACCEPTED' | 'EXPIRED' | 'REVOKED' | 'DECLINED'

export type AcceptedInvitationBody = {
  invitationId: string
  membershipId: string
  companyId: number
  userId: string
  role: Role
  membershipStatus: MembershipStatus
  invitationStatus: InvitationStatus
  acceptedAt: string | null
}

export type DeclinedInvitationBody = {
  invitationId: string
  companyId: number
  status: InvitationStatus
  declinedAt: string | null
}

export const MEMBERSHIP_STATUS_LABELS: Readonly<Record<MembershipStatus, string>> = {
  ACTIVE: t('membershipActive'),
  SUSPENDED: t('membershipSuspended'),
  INACTIVE: t('membershipInactive'),
}
