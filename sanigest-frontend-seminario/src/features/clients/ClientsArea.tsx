import { faBriefcase } from '@fortawesome/free-solid-svg-icons'
import { Navigate } from 'react-router'
import { useGetMyCompaniesQuery } from '@/features/session/sessionApi'
import { AppLayout } from '@/layouts/AppLayout'
import type { AppModule } from '@/layouts/modules'
import { translator } from '@/shared/i18n'
import { LoadingScreen } from '@/shared/ui'
import { CLIENTS_PATH, clientsOf } from './model/useClients'

const layout = translator('layout')

const MODULES: readonly AppModule[] = [{ to: CLIENTS_PATH, label: layout('myClients'), icon: faBriefcase }]

/** Área del contador de varias empresas: no depende de la empresa activa. Quien no lo es vuelve a la bienvenida. */
export function ClientsArea() {
  const { data, isLoading } = useGetMyCompaniesQuery()
  if (isLoading) return <LoadingScreen message={layout('loadingCompanies')} />
  if (clientsOf(data).length === 0) return <Navigate to="/welcome" replace />
  return <AppLayout modules={MODULES} area="clients" />
}
