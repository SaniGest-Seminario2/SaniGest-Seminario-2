import { getErrorMessage } from '@/shared/api'
import { ListPanel } from '@/shared/components/ListPanel'
import { useListQueryParams } from '@/shared/hooks/useListQueryParams'
import { translator } from '@/shared/i18n'
import { formatDateTime } from '@/shared/lib/formatDate'
import { PageHeader, type Column } from '@/shared/ui'
import { useGetPlatformAccessesQuery } from './platformApi'
import { actionText, type PlatformAccessEntry } from './types'

const t = translator('platform')
const doc = translator('documents')

const COLUMNS: readonly Column<PlatformAccessEntry>[] = [
  { key: 'date', header: doc('date'), render: (a) => formatDateTime(a.occurredAt) },
  { key: 'actor', header: t('who'), render: (a) => a.actorEmail },
  { key: 'action', header: t('what'), render: actionText },
  { key: 'reason', header: doc('reason'), render: (a) => a.reason ?? '—' },
]

export function PlatformAccessesPage() {
  const list = useListQueryParams({})
  const { data, error, isFetching, refetch } = useGetPlatformAccessesQuery(
    { page: list.page, size: 20 }, { refetchOnMountOrArgChange: true })
  return (
    <>
      <PageHeader title={t('accesses')}
        description={t('accessesText')} />
      <ListPanel
        caption={t('accesses')}
        filter={[]}
        note={t('accessesNote')}
        columns={COLUMNS}
        rowKey={(a) => a.id}
        data={data}
        loading={isFetching}
        errorMessage={error ? getErrorMessage(error) : null}
        onRetry={() => void refetch()}
        onPageChange={list.setPage}
        emptyText={t('noAccesses')}
        noResultsText={t('noAccesses')}
        filtered={false}
        noun={t('accessNoun')}
        showTotal
      />
    </>
  )
}
