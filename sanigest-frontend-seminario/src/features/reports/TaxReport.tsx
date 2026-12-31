import { useState, type ReactNode } from 'react'
import { Link } from 'react-router'
import { StrongText } from '@/shared/components/StrongText'
import { getErrorMessage } from '@/shared/api'
import { featureFlags } from '@/shared/config/env'
import { useSingleSubmit } from '@/shared/hooks/useSingleSubmit'
import { translator } from '@/shared/i18n'
import { formatBusinessDate, todayIso } from '@/shared/lib/businessDate'
import { downloadFile } from '@/shared/lib/download'
import { Alert, Badge, Button, Panel, SelectField, Spinner } from '@/shared/ui'
import { monthLabel } from './model/monthClosing'
import { useReportsAccess } from '@/features/access/reportsAccess'
import { dueDate, offeredMonths, type TaxReportFile, type TaxReportParams } from './model/taxReport'
import styles from './Reports.module.css'
import { DOWNLOAD_TXT } from './model/texts'

const t = translator('reports')
const common = translator('common')

export function MonthPicker({ month, onChange }: { month: string; onChange: (month: string) => void }) {
  return (
    <div className={styles.month}>
      <SelectField label={t('month')} options={offeredMonths(todayIso()).map((value) => ({ value, label: monthLabel(value) }))} value={month}
        onChange={(e) => onChange(e.target.value)} />
    </div>
  )
}

type Query<T> = { currentData?: T; error?: unknown; isFetching: boolean; refetch: () => unknown }

/** When the month changes it waits for the new data (`currentData`): another month's is never shown. On returning to the same one the last thing is seen while it updates. */
export function TaxReportResult<T>({ format, query, children }: { format: string; query: Query<T>; children: (report: T) => ReactNode }) {
  if (query.error && !query.isFetching) {
    return (
      <Alert variant="error" title={t('formFailed', { form: format })}>
        <p>{getErrorMessage(query.error)}</p>
        <Button variant="link" onClick={() => void query.refetch()}>{common('retry')}</Button>
      </Alert>
    )
  }
  return !query.currentData ? <Spinner /> : <>{children(query.currentData)}</>
}

export function MissingTaxId({ taxId }: { taxId: string | null }) {
  if (taxId !== null) return null
  return (
    <Alert variant="error" title={t('missingTaxId')}>
      <StrongText as={(text) => <Link to="/team/company">{text}</Link>}>{t('missingTaxIdText')}</StrongText>
    </Alert>
  )
}

type FileProps = TaxReportParams & {
  format: string
  taxId: string | null
  /** Records that go in the file. */
  ready: number
  fetchFile: (params: TaxReportParams) => PromiseLike<{ data?: TaxReportFile; error?: unknown }>
  /** What is submitted and by when. */
  children: (due: string) => string
}

/** Downloading requires `REPORTS_EXPORT`. */
export function TaxReportFilePanel({ companyId, month, format, taxId, ready, fetchFile, children }: FileProps) {
  const { canExport } = useReportsAccess()
  const [failure, setFailure] = useState<string | null>(null)
  const [download, downloading] = useSingleSubmit(async (params: TaxReportParams) => {
    setFailure(null)
    const { data, error } = await fetchFile(params)
    if (data) downloadFile(data.fileName, new Blob([data.content], { type: 'text/plain' }))
    else setFailure(getErrorMessage(error))
  })
  return (
    <Panel className={styles.report}>
      <div className={styles.head}>
        <h2>{t('formOf', { form: format, month: monthLabel(month) })}</h2>
        {featureFlags.mockReports && <Badge tone="info">{common('mockBadge')}</Badge>}
        {canExport && ready > 0 && taxId !== null && (
          <Button onClick={() => void download({ companyId, month })} loading={downloading} loadingText={t('preparing')}>{DOWNLOAD_TXT}</Button>
        )}
      </div>
      {failure && <Alert variant="error">{failure}</Alert>}
      <p className={styles.note}>{children(formatBusinessDate(dueDate(month)))}</p>
    </Panel>
  )
}
