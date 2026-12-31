import { faBriefcase } from '@fortawesome/free-solid-svg-icons'
import { Navigate } from 'react-router'
import { useGetMyCompaniesQuery } from '@/features/session/sessionApi'
import { AppLayout } from './AppLayout'
import type { AppModule } from './modules'
import { translator } from '@/shared/i18n'
import { LoadingScreen } from '@/shared/ui'
import { CLIENTS_PATH, clientsOf } from '@/features/clients/model/useClients'

const layout = translator('layout')

const MODULES: readonly AppModule[] = [{ to: CLIENTS_PATH, label: layout('myClients'), icon: faBriefcase }]

/** Area of the accountant of several companies: it does not depend on the active company. Whoever is not one goes back to the welcome page. */
export function ClientsArea() {
  const { data, isLoading } = useGetMyCompaniesQuery()
  if (isLoading) return <LoadingScreen message={layout('loadingCompanies')} />
  if (clientsOf(data).length === 0) return <Navigate to="/welcome" replace />
  return <AppLayout modules={MODULES} area="clients" />
}
