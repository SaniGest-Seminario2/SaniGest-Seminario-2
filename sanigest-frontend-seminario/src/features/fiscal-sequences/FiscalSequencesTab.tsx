import { useState } from 'react'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { usePermission } from '@/features/company/usePermission'
import { getErrorMessage } from '@/shared/api'
import { useToast } from '@/shared/components/Toast'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { Alert, Button, DataTable, Panel, SelectField, type Column } from '@/shared/ui'
import { useGetFiscalSequencesQuery, useSetSimulatedResultMutation } from './fiscalSequencesApi'
import { SequenceRangeDialog } from './SequenceRangeDialog'
import { isElectronic, SERIES_LABELS, SIMULATED_RESULT_LABELS, type FiscalSequence, type SimulatedResult } from './types'
import styles from './FiscalSequencesTab.module.css'

const count = new Intl.NumberFormat('en-US')
const RESULTS = Object.entries(SIMULATED_RESULT_LABELS).map(([value, label]) => ({ value, label }))

const remaining = (s: FiscalSequence) => {
  if (s.rangeEnd === null) return isElectronic(s.series) ? 'Falta cargar el rango' : 'Sin rango cargado'
  return s.next > s.rangeEnd ? 'Agotado' : count.format(s.rangeEnd - s.next + 1)
}

const COLUMNS: readonly Column<FiscalSequence>[] = [
  { key: 'series', header: 'Comprobante', render: (s) => `${s.series} · ${SERIES_LABELS[s.series]}` },
  { key: 'next', header: 'Próximo', render: (s) => count.format(s.next) },
  { key: 'end', header: 'Hasta', render: (s) => (s.rangeEnd === null ? '—' : count.format(s.rangeEnd)) },
  { key: 'left', header: 'Disponibles', render: remaining },
  { key: 'expires', header: 'Vence', render: (s) => (s.expiresOn ? formatBusinessDate(s.expiresOn) : '—') },
]

/** Rangos de comprobantes autorizados por la DGII y, en desarrollo, qué responde la DGII simulada. */
export function FiscalSequencesTab() {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const canUpdate = usePermission('COMPANY_SETTINGS_UPDATE')
  const { currentData, error, isFetching, refetch } = useGetFiscalSequencesQuery(companyId, { refetchOnMountOrArgChange: true })
  const [simulate, simulation] = useSetSimulatedResultMutation()
  const [editing, setEditing] = useState<FiscalSequence | null>(null)
  const [toast, showToast] = useToast()
  const rows = currentData?.sequences.filter((s) => currentData.electronicAvailable || !isElectronic(s.series))

  return (
    <>
      {toast}
      <Panel className={styles.panel}>
        <h2>Comprobantes fiscales</h2>
        <p>Los rangos que te autorizó la DGII. {currentData?.electronicAvailable
          && 'Las series E se usan con la modalidad de facturación electrónica (Configuración, Fiscal).'}</p>
        <DataTable caption="Rangos de comprobantes" columns={COLUMNS} rows={rows} rowKey={(s) => s.series} loading={isFetching}
          error={error} onRetry={() => void refetch()} bare
          actions={canUpdate ? (s) => <Button variant="secondary" onClick={() => setEditing(s)}>Cargar rango</Button> : undefined} />
      </Panel>
      {currentData?.simulatedResult && (
        <Panel className={styles.panel}>
          <h3>DGII simulada</h3>
          <p>Solo para pruebas: nada se envía a la DGII y las facturas electrónicas no tienen validez fiscal.</p>
          {simulation.error && <Alert variant="error">{getErrorMessage(simulation.error)}</Alert>}
          <SelectField label="Al recibir una factura, la DGII" options={RESULTS} value={currentData.simulatedResult}
            disabled={!canUpdate || simulation.isLoading}
            onChange={(event) => void simulate({ companyId, result: event.target.value as SimulatedResult })} />
        </Panel>
      )}
      {editing && (
        <SequenceRangeDialog companyId={companyId} sequence={editing} onClose={() => setEditing(null)}
          onSaved={() => { setEditing(null); showToast('Rango guardado') }} />
      )}
    </>
  )
}
