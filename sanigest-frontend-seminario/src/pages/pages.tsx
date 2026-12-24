import { EmptyState, PageHeader, Panel } from '@/shared/ui'
import { MessageScreen } from '@/shared/ui/screens'

/** Páginas mínimas dentro del AppLayout; se reemplazan al migrar cada módulo. */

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
