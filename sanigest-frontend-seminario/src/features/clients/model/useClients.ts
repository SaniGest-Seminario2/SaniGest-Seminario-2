import { useGetMyCompaniesQuery } from '@/features/session/sessionApi'
import { featureFlags } from '@/shared/config/env'
import type { MyCompanyBody } from '@/shared/types/session'

export const CLIENTS_PATH = '/clients'
/** Con una sola empresa, sus reportes ya son la pantalla del contador. */
const MIN_CLIENTS = 2

const active = (companies: readonly MyCompanyBody[] | undefined) => (companies ?? []).filter((c) => c.membershipStatus === 'ACTIVE')

/** Empresas que el usuario lleva como contador; vacío si no son al menos dos. */
export function clientsOf(companies: readonly MyCompanyBody[] | undefined): MyCompanyBody[] {
  const clients = active(companies).filter((c) => c.role === 'ACCOUNTANT')
  return featureFlags.reports && clients.length >= MIN_CLIENTS ? clients : []
}

/** Quien solo lleva clientes empieza en "Mis clientes"; si además tiene otra empresa, elige en la bienvenida. */
export const startsInClients = (companies: readonly MyCompanyBody[]) =>
  clientsOf(companies).length > 0 && active(companies).every((c) => c.role === 'ACCOUNTANT')

export const useHasClients = () => clientsOf(useGetMyCompaniesQuery().data).length > 0
