import { EmptyState, LinkButton, PageHeader, Panel } from '@/shared/ui'

type ComingSoonPageProps = {
  /** Título del módulo (h1), igual que en sus otras pantallas. */
  title: string
  description?: string
  backTo: string
  backLabel: string
}

/** Destino de acciones que la maqueta ya muestra pero que aún no tienen backend: evita enlaces rotos. */
export function ComingSoonPage({ title, description, backTo, backLabel }: ComingSoonPageProps) {
  return (
    <>
      <PageHeader title={title} description={description} />
      <Panel>
        <EmptyState title="Próximamente" description="Esta sección todavía está en construcción."
          action={<LinkButton to={backTo}>{backLabel}</LinkButton>} />
      </Panel>
    </>
  )
}
