import type { Schemas } from '@/shared/api'
import { translator } from '@/shared/i18n'

const t = translator('common')

/** Types of the gateway's REST contract (see the backend's docs/api-reference.md). */

export type Role = Schemas['MembershipBody']['role']

export type MembershipStatus = Schemas['MembershipBody']['status']

export type UserBody = Schemas['UserBody']

export type MyCompanyBody = Schemas['MyCompanyBody']

export type MyInvitationBody = Schemas['MyInvitationBody']

/** Indicative for the UI: the backend is still the authority. */
export type EffectivePermissionsBody = Schemas['EffectivePermissionsBody']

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

export type InvitationStatus = Schemas['InvitationDetailBody']['status']

export type AcceptedInvitationBody = Schemas['AcceptedInvitationBody']

export type DeclinedInvitationBody = Schemas['DeclinedInvitationBody']

export const MEMBERSHIP_STATUS_LABELS: Readonly<Record<MembershipStatus, string>> = {
  ACTIVE: t('membershipActive'),
  SUSPENDED: t('membershipSuspended'),
  INACTIVE: t('membershipInactive'),
}
