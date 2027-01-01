import { useState } from 'react'
import { Link } from 'react-router'
import { usePermission } from '@/hooks/company/usePermission'
import { getErrorMessage } from '@/errors/apiError'
import { Indicators } from '@/components/common/Indicators'
import { ListPanel, ListRowActions } from '@/components/common/ListPanel'
import { translator } from '@/shared/i18n'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { collectPages, downloadCsv, tooManyRowsMessage } from '@/shared/lib/csv'
import { formatMoney } from '@/shared/lib/money'
import { Alert, Badge, Button, LinkButton, PageHeader, type Column } from '@/components/ui'
import { AGING_SUMMARY_FIELD, hasBalance } from '@/services/shared-ledger/aging'
import { agingCsv, type AgingReport, type AgingRow } from '@/services/shared-ledger/agingReport'
import { AGING_BUCKETS, AGING_LABELS, type AgingBucket } from '@/types/sharedLedger'
import { EXPORT_LABEL, EXPORT_FAILED, MOCK_BADGE } from '@/constants/sharedLedger'

const t = translator('ledger')
const common = translator('common')
const doc = translator('documents')

type Props = {
  title: string
  description: string
  /** Header of the first column: "Cliente" or "Proveedor". */
  party: string
  /** In plural and lowercase, for the footer and the notices: "clientes" or "proveedores". */
  noun: string
  emptyText: string
  /** List the report comes from and the parameter it filters with: `/receivables` and `customerId`. */
  list: { path: string; param: string; label: string }
  /** Name of the CSV without the date or the extension. */
  fileName: string
  mocked: boolean
  query: { data?: AgingReport; error?: unknown; isFetching: boolean; refetch: () => unknown }
  onPageChange: (page: number) => void
  /** Page of the report freshly read from the server, to export. */
  fetchPage: (page: number) => Promise<AgingReport>
}

/** Aging of balances per customer or per supplier. Each amount opens the list with those accounts. */
export function AgingReportView({ title, description, party, noun, emptyText, list, fileName, mocked, query, onPageChange, fetchPage }: Props) {
  const canExport = usePermission('REPORTS_EXPORT')
  const [exporting, setExporting] = useState(false)
  const [exportError, setExportError] = useState<string | null>(null)
  const { data, error, isFetching, refetch } = query

  const hrefOf = (row: AgingRow, aging?: AgingBucket) =>
    `${list.path}?${new URLSearchParams({ [list.param]: row.id, ...(aging && { aging }) }).toString()}`

  async function exportCsv() {
    setExporting(true)
    setExportError(null)
    try {
      let asOf = ''
      const result = await collectPages(async (page) => {
        const report = await fetchPage(page)
        asOf = report.asOf
        return report
      })
      if (result.ok) downloadCsv(`${fileName}_${asOf}.csv`, agingCsv(party, result.rows))
      else setExportError(tooManyRowsMessage(result.total, noun))
    } catch {
      setExportError(EXPORT_FAILED)
    } finally {
      setExporting(false)
    }
  }

  const columns: readonly Column<AgingRow>[] = [
    { key: 'name', header: party, render: (agingRow) => agingRow.name },
    ...AGING_BUCKETS.map((bucket): Column<AgingRow> => ({
      key: bucket,
      header: AGING_LABELS[bucket],
      align: 'end',
      render: (agingRow) => {
        const amount = agingRow[AGING_SUMMARY_FIELD[bucket]]
        return hasBalance(amount) ? <Link to={hrefOf(agingRow, bucket)}>{formatMoney(amount)}</Link> : '—'
      },
    })),
    { key: 'outstanding', header: doc('balanceDue'), align: 'end', render: (agingRow) => <strong>{formatMoney(agingRow.outstanding)}</strong> },
  ]
  const summary = data?.summary

  return (
    <>
      <PageHeader title={title} description={description} actions={<LinkButton to={list.path}>{list.label}</LinkButton>} />
      <Indicators items={[
        { label: doc('balanceDue'), value: summary && formatMoney(summary.outstanding) },
        { label: t('overdueTotal'), value: summary && formatMoney(summary.overdue) },
        ...AGING_BUCKETS.map((bucket) => ({
          label: AGING_LABELS[bucket], value: summary && formatMoney(summary[AGING_SUMMARY_FIELD[bucket]]),
        })),
      ]} />
      <ListPanel
        caption={title}
        filter={[]}
        extraFilters={canExport && (
          <Button variant="secondary" onClick={() => void exportCsv()} loading={exporting} loadingText={common('exporting')}
            disabled={!data || data.totalElements === 0}>{EXPORT_LABEL}</Button>
        )}
        note={<>{data && t('balancesAsOf', { date: formatBusinessDate(data.asOf) })}{mocked && <> <Badge tone="info">{MOCK_BADGE}</Badge></>}</>}
        columns={columns}
        rowKey={(agingRow) => agingRow.id}
        actions={(agingRow) => <ListRowActions><LinkButton to={hrefOf(agingRow)}>{t('viewAccounts')}</LinkButton></ListRowActions>}
        data={data}
        loading={isFetching}
        errorMessage={error ? getErrorMessage(error) : null}
        onRetry={() => void refetch()}
        onPageChange={onPageChange}
        emptyText={emptyText}
        noResultsText={emptyText}
        filtered={false}
        showTotal
        noun={noun}
      />
      {exportError && <Alert variant="error">{exportError}</Alert>}
    </>
  )
}
