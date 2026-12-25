import { getErrorMessage } from '@/shared/api'
import { ListPanel } from '@/shared/components/ListPanel'
import { useListQueryParams } from '@/shared/hooks/useListQueryParams'
import { formatDateTime } from '@/shared/lib/formatDate'
import { PageHeader, type Column } from '@/shared/ui'
import { useGetPlatformAccessesQuery } from './platformApi'
import { ACTION_LABELS, type PlatformAccessEntry } from './types'

const COLUMNS: readonly Column<PlatformAccessEntry>[] = [
  { key: 'date', header: 'Fecha', render: (a) => formatDateTime(a.occurredAt) },
  { key: 'actor', header: 'Quién', render: (a) => a.actorEmail },
  { key: 'action', header: 'Qué hizo', render: (a) => (a.companyName ? `${ACTION_LABELS[a.action]} ${a.companyName}` : ACTION_LABELS[a.action]) },
  { key: 'reason', header: 'Motivo', render: (a) => a.reason ?? '—' },
]

export function PlatformAccessesPage() {
  const list = useListQueryParams({})
  const { data, error, isFetching, refetch } = useGetPlatformAccessesQuery(
    { page: list.page, size: 20 }, { refetchOnMountOrArgChange: true })
  return (
    <>
      <PageHeader title="Registro de accesos"
        description="Quién de SaniGest usó este panel, cuándo y por qué. Nadie puede cambiarlo ni borrarlo." />
      <ListPanel
        caption="Registro de accesos"
        filter={[]}
        note="Las pantallas generales se anotan una vez por hora; abrir una empresa, siempre."
        columns={COLUMNS}
        rowKey={(a) => a.id}
        data={data}
        loading={isFetching}
        errorMessage={error ? getErrorMessage(error) : null}
        onRetry={() => void refetch()}
        onPageChange={list.setPage}
        emptyText="Aún no hay accesos registrados."
        noResultsText="Aún no hay accesos registrados."
        filtered={false}
        noun="accesos"
        showTotal
      />
    </>
  )
}
