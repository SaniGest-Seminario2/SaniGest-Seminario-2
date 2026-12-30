import { useGetMyCompaniesQuery } from '@/features/session/sessionApi'
import { featureFlags } from '@/shared/config/env'
import type { MyCompanyBody } from '@/shared/types/session'

export const CLIENTS_PATH = '/clients'
/** With a single company, its reports are already the accountant's screen. */
const MIN_CLIENTS = 2

const active = (companies: readonly MyCompanyBody[] | undefined) => (companies ?? []).filter((c) => c.membershipStatus === 'ACTIVE')

/** Companies the user handles as an accountant; empty if they are not at least two. */
export function clientsOf(companies: readonly MyCompanyBody[] | undefined): MyCompanyBody[] {
  const clients = active(companies).filter((c) => c.role === 'ACCOUNTANT')
  return featureFlags.reports && clients.length >= MIN_CLIENTS ? clients : []
}

/** Whoever only handles clients starts in "Mis clientes"; if they also have another company, they choose on the welcome page. */
export const startsInClients = (companies: readonly MyCompanyBody[]) =>
  clientsOf(companies).length > 0 && active(companies).every((c) => c.role === 'ACCOUNTANT')

export const useHasClients = () => clientsOf(useGetMyCompaniesQuery().data).length > 0
