import { useState } from 'react'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { usePermission } from '@/hooks/company/usePermission'
import { ELECTRONIC_STATUS_LABELS, POLL_MS } from '@/types/invoices'
import { electronicMessage } from '@/services/invoices/electronicMessage'
import { getErrorMessage } from '@/errors/apiError'
import { Toast } from '@/components/common/Toast'
import { useToast } from '@/hooks/common/useToast'
import { translator } from '@/shared/i18n'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatDateTime } from '@/shared/lib/formatDate'
import { Alert, Button, DataTable, Panel, SelectField, type Column } from '@/components/ui'
import { useGetFiscalSequencesQuery, useResendFiscalVoidMutation, useSetSimulatedResultMutation } from '@/apis/fiscal-sequences/fiscalSequencesApi'
import { SequenceRangeDialog } from './SequenceRangeDialog'
import { VoidRangeDialog } from './VoidRangeDialog'
import {
  canVoid, isElectronic, SERIES_LABELS, SIMULATED_RESULT_LABELS, VOID_TYPE_LABELS, type FiscalSequence, type SimulatedResult, type VoidedRange,
} from '@/types/fiscalSequences'
import styles from './FiscalSequencesTab.module.css'

const t = translator('sequences')
const doc = translator('documents')

const count = new Intl.NumberFormat('en-US')
const RESULTS = Object.entries(SIMULATED_RESULT_LABELS).map(([value, label]) => ({ value, label }))

const remaining = (s: FiscalSequence) => {
  if (s.rangeEnd === null) return isElectronic(s.series) ? t('missingRange') : t('noRange')
  return s.next > s.rangeEnd ? t('usedUp') : count.format(s.rangeEnd - s.next + 1)
}

const COLUMNS: readonly Column<FiscalSequence>[] = [
  { key: 'series', header: t('receipt'), render: (s) => `${s.series} · ${SERIES_LABELS[s.series]}` },
  { key: 'next', header: t('next'), render: (s) => count.format(s.next) },
  { key: 'end', header: t('last'), render: (s) => (s.rangeEnd === null ? '—' : count.format(s.rangeEnd)) },
  { key: 'left', header: t('available'), render: remaining },
  { key: 'expires', header: t('expires'), render: (s) => (s.expiresOn ? formatBusinessDate(s.expiresOn) : '—') },
]

const VOID_COLUMNS: readonly Column<VoidedRange>[] = [
  { key: 'series', header: t('series'), render: (v) => v.series },
  { key: 'numbers', header: t('numbers'), render: (v) => (v.from === v.to ? count.format(v.from) : t('range', { from: count.format(v.from), to: count.format(v.to) })) },
  { key: 'reason', header: doc('reason'), render: (v) => v.reason },
  { key: 'by', header: t('voidedBy'), render: (v) => `${v.createdBy} · ${formatDateTime(v.createdAt)}` },
  {
    key: 'status', header: 'DGII',
    render: (v) => (v.status === null ? (v.dgiiType ? VOID_TYPE_LABELS[v.dgiiType] : t('reportIn608')) : [ELECTRONIC_STATUS_LABELS[v.status], v.message && electronicMessage(v.message)].filter(Boolean).join(': ')),
  },
]
const isWaiting = (v: VoidedRange) => v.status === 'PENDING' || v.status === 'IN_PROCESS'

/** Receipt ranges authorized by the DGII and, in development, what the simulated DGII answers. */
export function FiscalSequencesTab() {
  const companyId = useActiveCompanyId() as number
  const canUpdate = usePermission('COMPANY_SETTINGS_UPDATE')
  const { currentData, error, isFetching, refetch } = useGetFiscalSequencesQuery(companyId, { refetchOnMountOrArgChange: true })
  // The DGII answers in the background.
  useGetFiscalSequencesQuery(companyId, { pollingInterval: currentData?.voids.some(isWaiting) ? POLL_MS : 0 })
  const [resend, resending] = useResendFiscalVoidMutation()
  const [voiding, setVoiding] = useState<(FiscalSequence & { rangeEnd: number }) | null>(null)
  const [simulate, simulation] = useSetSimulatedResultMutation()
  const [editing, setEditing] = useState<FiscalSequence | null>(null)
  const [toast, showToast] = useToast()
  const rows = currentData?.sequences.filter((s) => currentData.electronicAvailable || !isElectronic(s.series))

  return (
    <>
      <Toast {...toast} />
      <Panel className={styles.panel}>
        <h2>{t('title')}</h2>
        <p>{t('intro')} {currentData?.electronicAvailable && t('introElectronic')}</p>
        <DataTable caption={t('rangesCaption')} columns={COLUMNS} rows={rows} rowKey={(s) => s.series} loading={isFetching && !currentData}
          error={error} onRetry={() => void refetch()} bare
          actions={canUpdate ? (s) => (
            <>
              <Button variant="secondary" onClick={() => setEditing(s)}>{t('loadRange')}</Button>{' '}
              {canVoid(s) && <Button variant="secondary" onClick={() => setVoiding(s)}>{t('voidUnused')}</Button>}
            </>
          ) : undefined} />
      </Panel>
      {currentData && currentData.voids.length > 0 && (
        <Panel className={styles.panel}>
          <h3>{t('voidedNumbers')}</h3>
          {resending.error && <Alert variant="error">{getErrorMessage(resending.error)}</Alert>}
          <DataTable caption={t('voidedNumbers')} columns={VOID_COLUMNS} rows={currentData.voids} rowKey={(v) => v.id} bare
            actions={canUpdate ? (v) => (v.status === 'REJECTED'
              ? <Button variant="secondary" disabled={resending.isLoading} onClick={() => void resend({ companyId, id: v.id })}>{t('resend')}</Button>
              : null) : undefined} />
        </Panel>
      )}
      {currentData?.simulatedResult && (
        <Panel className={styles.panel}>
          <h3>{t('testTitle')}</h3>
          <p>{t('testText')}</p>
          {simulation.error && <Alert variant="error">{getErrorMessage(simulation.error)}</Alert>}
          <SelectField label={t('dgiiAnswer')} options={RESULTS} value={currentData.simulatedResult}
            disabled={!canUpdate || simulation.isLoading}
            onChange={(event) => void simulate({ companyId, result: event.target.value as SimulatedResult })} />
        </Panel>
      )}
      {voiding && (
        <VoidRangeDialog companyId={companyId} sequence={voiding} onClose={() => setVoiding(null)}
          onSaved={() => { setVoiding(null); showToast(t('voided')) }} />
      )}
      {editing && (
        <SequenceRangeDialog companyId={companyId} sequence={editing} onClose={() => setEditing(null)}
          onSaved={() => { setEditing(null); showToast(t('rangeSaved')) }} />
      )}
    </>
  )
}
