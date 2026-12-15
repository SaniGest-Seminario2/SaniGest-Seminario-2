import { useGetMeQuery } from '@/features/session/sessionApi'
import { getErrorMessage } from '@/shared/api'
import { Alert, EmptyState, PageHeader, Panel, Spinner } from '@/shared/ui'
import { MessageScreen } from '@/shared/ui/screens'

/** Páginas mínimas dentro del AppLayout; se reemplazan al migrar cada módulo. */

export function NewCustomerPage() {
  return (
    <>
      <PageHeader title="Nuevo cliente" description="Registra un cliente de tu empresa." />
      <Panel><EmptyState title="Próximamente" /></Panel>
    </>
  )
}

export function ProfilePage() {
  const { data, error, isLoading } = useGetMeQuery()
  return (
    <>
      <PageHeader title="Mi perfil" />
      <Panel>
        {isLoading && <Spinner label="Cargando perfil…" />}
        {!isLoading && (error || !data) && <Alert variant="error">{getErrorMessage(error)}</Alert>}
        {data && (
          <dl>
            <dt>Nombre</dt><dd>{data.firstName} {data.lastName}</dd>
            <dt>Correo</dt><dd>{data.email}</dd>
          </dl>
        )}
      </Panel>
    </>
  )
}

export function NoAccessPage() {
  return (
    <>
      <PageHeader title="Sin acceso" />
      <Panel><EmptyState title="Tu rol en esta empresa no permite ver esta página." /></Panel>
    </>
  )
}

export function NotFoundPage() {
  return <MessageScreen title="Página no encontrada" message="La dirección no existe." />
}
