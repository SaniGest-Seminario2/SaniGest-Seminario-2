import { TABLE_PAGE_SIZE } from '@/constants/pagination'
import { getErrorMessage } from '@/errors/apiError'
import { ListPanel } from '@/components/common/ListPanel'
import { useListQueryParams } from '@/hooks/common/useListQueryParams'
import { translator } from '@/shared/i18n'
import { formatDateTime } from '@/shared/lib/formatDate'
import { PageHeader, type Column } from '@/components/ui'
import { useGetPlatformAccessesQuery } from '@/apis/platform/platformApi'
import { actionText, type PlatformAccessEntry } from '@/types/platform'

const t = translator('platform')
const doc = translator('documents')

const COLUMNS: readonly Column<PlatformAccessEntry>[] = [
  { key: 'date', header: doc('date'), render: (access) => formatDateTime(access.occurredAt) },
  { key: 'actor', header: t('who'), render: (access) => access.actorEmail },
  { key: 'action', header: t('what'), render: actionText },
  { key: 'reason', header: doc('reason'), render: (access) => access.reason ?? '—' },
]

export function PlatformAccessesPage() {
  const list = useListQueryParams({})
  const { data, error, isFetching, refetch } = useGetPlatformAccessesQuery(
    { page: list.page, size: TABLE_PAGE_SIZE }, { refetchOnMountOrArgChange: true })
  return (
    <>
      <PageHeader title={t('accesses')}
        description={t('accessesText')} />
      <ListPanel
        caption={t('accesses')}
        filter={[]}
        note={t('accessesNote')}
        columns={COLUMNS}
        rowKey={(access) => access.id}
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
