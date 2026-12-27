import { useState } from 'react'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { usePermission } from '@/features/company/usePermission'
import { ELECTRONIC_STATUS_LABELS, POLL_MS } from '@/features/invoices/model/types'
import { getErrorMessage } from '@/shared/api'
import { useToast } from '@/shared/components/Toast'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatDateTime } from '@/shared/lib/formatDate'
import { Alert, Button, DataTable, Panel, SelectField, type Column } from '@/shared/ui'
import { useGetFiscalSequencesQuery, useResendFiscalVoidMutation, useSetSimulatedResultMutation } from './fiscalSequencesApi'
import { SequenceRangeDialog } from './SequenceRangeDialog'
import { VoidRangeDialog } from './VoidRangeDialog'
import {
  canVoid, isElectronic, SERIES_LABELS, SIMULATED_RESULT_LABELS, VOID_TYPE_LABELS, type FiscalSequence, type SimulatedResult, type VoidedRange,
} from './types'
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

const VOID_COLUMNS: readonly Column<VoidedRange>[] = [
  { key: 'series', header: 'Serie', render: (v) => v.series },
  { key: 'numbers', header: 'Números', render: (v) => (v.from === v.to ? count.format(v.from) : `${count.format(v.from)} a ${count.format(v.to)}`) },
  { key: 'reason', header: 'Motivo', render: (v) => v.reason },
  { key: 'by', header: 'Anulado por', render: (v) => `${v.createdBy} · ${formatDateTime(v.createdAt)}` },
  {
    key: 'status', header: 'DGII',
    render: (v) => (v.status === null ? (v.dgiiType ? VOID_TYPE_LABELS[v.dgiiType] : 'Reportar en el 608') : [ELECTRONIC_STATUS_LABELS[v.status], v.message].filter(Boolean).join(': ')),
  },
]
const isWaiting = (v: VoidedRange) => v.status === 'PENDING' || v.status === 'IN_PROCESS'

/** Rangos de comprobantes autorizados por la DGII y, en desarrollo, qué responde la DGII simulada. */
export function FiscalSequencesTab() {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const canUpdate = usePermission('COMPANY_SETTINGS_UPDATE')
  const { currentData, error, isFetching, refetch } = useGetFiscalSequencesQuery(companyId, { refetchOnMountOrArgChange: true })
  // La DGII responde en segundo plano.
  useGetFiscalSequencesQuery(companyId, { pollingInterval: currentData?.voids.some(isWaiting) ? POLL_MS : 0 })
  const [resend, resending] = useResendFiscalVoidMutation()
  const [voiding, setVoiding] = useState<(FiscalSequence & { rangeEnd: number }) | null>(null)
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
        <DataTable caption="Rangos de comprobantes" columns={COLUMNS} rows={rows} rowKey={(s) => s.series} loading={isFetching && !currentData}
          error={error} onRetry={() => void refetch()} bare
          actions={canUpdate ? (s) => (
            <>
              <Button variant="secondary" onClick={() => setEditing(s)}>Cargar rango</Button>{' '}
              {canVoid(s) && <Button variant="secondary" onClick={() => setVoiding(s)}>Anular sin usar</Button>}
            </>
          ) : undefined} />
      </Panel>
      {currentData && currentData.voids.length > 0 && (
        <Panel className={styles.panel}>
          <h3>Números anulados</h3>
          {resending.error && <Alert variant="error">{getErrorMessage(resending.error)}</Alert>}
          <DataTable caption="Números anulados" columns={VOID_COLUMNS} rows={currentData.voids} rowKey={(v) => v.id} bare
            actions={canUpdate ? (v) => (v.status === 'REJECTED'
              ? <Button variant="secondary" disabled={resending.isLoading} onClick={() => void resend({ companyId, id: v.id })}>Reenviar</Button>
              : null) : undefined} />
        </Panel>
      )}
      {currentData?.simulatedResult && (
        <Panel className={styles.panel}>
          <h3>Ambiente de pruebas de facturación electrónica</h3>
          <p>Nada se envía a la DGII y las facturas electrónicas no tienen validez fiscal. Elige qué respuesta quieres probar.</p>
          {simulation.error && <Alert variant="error">{getErrorMessage(simulation.error)}</Alert>}
          <SelectField label="Al recibir una factura, la DGII" options={RESULTS} value={currentData.simulatedResult}
            disabled={!canUpdate || simulation.isLoading}
            onChange={(event) => void simulate({ companyId, result: event.target.value as SimulatedResult })} />
        </Panel>
      )}
      {voiding && (
        <VoidRangeDialog companyId={companyId} sequence={voiding} onClose={() => setVoiding(null)}
          onSaved={() => { setVoiding(null); showToast('Números anulados') }} />
      )}
      {editing && (
        <SequenceRangeDialog companyId={companyId} sequence={editing} onClose={() => setEditing(null)}
          onSaved={() => { setEditing(null); showToast('Rango guardado') }} />
      )}
    </>
  )
}
