import { useState, type ReactNode } from 'react'
import { Link } from 'react-router'
import { getErrorMessage } from '@/shared/api'
import { featureFlags } from '@/shared/config/env'
import { useSingleSubmit } from '@/shared/hooks/useSingleSubmit'
import { formatBusinessDate, todayIso } from '@/shared/lib/businessDate'
import { downloadFile } from '@/shared/lib/download'
import { Alert, Badge, Button, Panel, SelectField, Spinner } from '@/shared/ui'
import { monthLabel } from './model/monthClosing'
import { useReportsAccess } from './model/reportsAccess'
import { dueDate, offeredMonths, type TaxReportFile, type TaxReportParams } from './model/taxReport'
import styles from './Reports.module.css'

/** Lo que comparten las pantallas del 606, el 607 y el 608. */

export const DOWNLOAD_TXT = 'Descargar TXT'

export function MonthPicker({ month, onChange }: { month: string; onChange: (month: string) => void }) {
  return (
    <div className={styles.month}>
      <SelectField label="Mes" options={offeredMonths(todayIso()).map((value) => ({ value, label: monthLabel(value) }))} value={month}
        onChange={(e) => onChange(e.target.value)} />
    </div>
  )
}

type Query<T> = { currentData?: T; error?: unknown; isFetching: boolean; refetch: () => unknown }

/** Al cambiar de mes se espera a lo nuevo (`currentData`): nunca se muestra lo de otro mes. Al volver al mismo se ve lo último mientras se actualiza. */
export function TaxReportResult<T>({ format, query, children }: { format: string; query: Query<T>; children: (report: T) => ReactNode }) {
  if (query.error && !query.isFetching) {
    return (
      <Alert variant="error" title={`No se pudo cargar el ${format}`}>
        <p>{getErrorMessage(query.error)}</p>
        <Button variant="link" onClick={() => void query.refetch()}>Reintentar</Button>
      </Alert>
    )
  }
  return !query.currentData ? <Spinner /> : <>{children(query.currentData)}</>
}

export function MissingTaxId({ taxId }: { taxId: string | null }) {
  if (taxId !== null) return null
  return (
    <Alert variant="error" title="Falta el RNC de la empresa">
      El archivo lleva el RNC o la cédula de quien declara. <Link to="/team/company">Complétalo en los datos de la empresa</Link>.
    </Alert>
  )
}

type FileProps = TaxReportParams & {
  format: string
  taxId: string | null
  /** Registros que van en el archivo. */
  ready: number
  fetchFile: (params: TaxReportParams) => PromiseLike<{ data?: TaxReportFile; error?: unknown }>
  /** Qué se envía; sigue la fecha límite. */
  children: ReactNode
}

/** Descargar requiere `REPORTS_EXPORT`. */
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
        <h2>{format} de {monthLabel(month)}</h2>
        {featureFlags.mockReports && <Badge tone="info">Datos de prueba</Badge>}
        {canExport && ready > 0 && taxId !== null && (
          <Button onClick={() => void download({ companyId, month })} loading={downloading} loadingText="Preparando…">{DOWNLOAD_TXT}</Button>
        )}
      </div>
      {failure && <Alert variant="error">{failure}</Alert>}
      <p className={styles.note}>{children} a más tardar el {formatBusinessDate(dueDate(month))}.</p>
    </Panel>
  )
}
