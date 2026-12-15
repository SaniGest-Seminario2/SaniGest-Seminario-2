import type { MembershipStatus, Role } from '@/shared/types/session'

export type MembershipBody = {
  membershipId: string
  companyId: number
  userId: string
  role: Role
  status: MembershipStatus
  joinedAt: string | null
  updatedAt: string | null
  // Aún no los envía el backend (hay un ticket pendiente). Opcionales a propósito: ver memberDisplayName.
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
}
