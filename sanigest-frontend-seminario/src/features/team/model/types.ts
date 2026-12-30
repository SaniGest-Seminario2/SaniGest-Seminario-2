import type { Schemas } from '@/shared/api'
import type { MembershipStatus, Role } from '@/shared/types/session'

export type MembershipBody = Schemas['MembershipBody']

export type OwnershipTransferBody = Schemas['OwnershipTransferBody']

export type MembersQuery = {
  companyId: number
  page: number
  size: number
  status?: MembershipStatus
  role?: Role
  /** First name, last name or email (max. 100). */
  q?: string
}

export type InvitationStatus = InvitationDetailBody['status']

export type InvitationSort = 'createdAt,desc' | 'createdAt,asc' | 'expiresAt,asc' | 'expiresAt,desc'

export type InvitationDetailBody = Schemas['InvitationDetailBody']

export type InvitationsQuery = {
  companyId: number
  page: number
  size: number
  status?: InvitationStatus
  role?: Role
  email?: string
  sort?: InvitationSort
}
