import type { MembershipStatus, Role } from '@/shared/types/session'

export type MembershipBody = {
  membershipId: string
  companyId: number
  userId: string
  role: Role
  status: MembershipStatus
  joinedAt: string | null
  updatedAt: string | null
  // Solo en el listado de miembros; nulos si el servicio de usuarios no respondió. Ver memberDisplayName.
  firstName?: string | null
  lastName?: string | null
  email?: string | null
}

export type OwnershipTransferBody = {
  companyId: number
  previousOwner: MembershipBody
  newOwner: MembershipBody
}

export type MembersQuery = {
  companyId: number
  page: number
  size: number
  status?: MembershipStatus
  role?: Role
  /** Nombre, apellido o correo (máx. 100). */
  q?: string
}

export type InvitationStatus = 'PENDING' | 'ACCEPTED' | 'EXPIRED' | 'REVOKED' | 'DECLINED'

export type InvitationSort = 'createdAt,desc' | 'createdAt,asc' | 'expiresAt,asc' | 'expiresAt,desc'

export type InvitationDetailBody = {
  id: string
  companyId: number
  email: string
  role: Role
  status: InvitationStatus
  invitedBy: string
  createdAt: string | null
  expiresAt: string | null
  updatedAt: string | null
  resendCount: number
  lastSentAt: string | null
  acceptedAt: string | null
  acceptedBy: string | null
  revokedAt: string | null
  revokedBy: string | null
  declinedAt: string | null
  declinedBy: string | null
}

export type InvitationsQuery = {
  companyId: number
  page: number
  size: number
  status?: InvitationStatus
  role?: Role
  email?: string
  sort?: InvitationSort
}
