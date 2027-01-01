import { useGetMyCompaniesQuery } from '@/apis/session/sessionApi'
import { featureFlags } from '@/shared/config/env'
import type { MyCompanyBody } from '@/types/membership'

export const CLIENTS_PATH = '/clients'
/** With a single company, its reports are already the accountant's screen. */
const MIN_CLIENTS = 2

const activeClients = (companies: readonly MyCompanyBody[] | undefined) => (companies ?? []).filter((company) => company.membershipStatus === 'ACTIVE')

/** Companies the user handles as an accountant; empty if they are not at least two. */
export function clientsOf(companies: readonly MyCompanyBody[] | undefined): MyCompanyBody[] {
  const clients = activeClients(companies).filter((company) => company.role === 'ACCOUNTANT')
  return featureFlags.reports && clients.length >= MIN_CLIENTS ? clients : []
}

/** Whoever only handles clients starts in "Mis clientes"; if they also have another company, they choose on the welcome page. */
export const startsInClients = (companies: readonly MyCompanyBody[]) =>
  clientsOf(companies).length > 0 && activeClients(companies).every((company) => company.role === 'ACCOUNTANT')

export const useHasClients = () => clientsOf(useGetMyCompaniesQuery().data).length > 0
