import { useState } from 'react'
import { SupplierPicker } from '@/components/suppliers/SupplierPicker'
import { getErrorMessage } from '@/errors/apiError'
import { translator } from '@/shared/i18n'
import { Actions, Alert, Button, Modal, SelectField } from '@/components/ui'
import { useSimulateReceivedInvoiceMutation } from '@/apis/purchases/receivedInvoicesApi'
import { SIMULATED_KIND_LABELS, SIMULATED_KINDS, type ReceivedInvoice, type SimulatedKind } from '@/types/receivedInvoices'

const t = translator('purchases')
const common = translator('common')

const KIND_OPTIONS = SIMULATED_KINDS.map((value) => ({ value, label: SIMULATED_KIND_LABELS[value] }))

type Props = { companyId: number; onReceived: (invoice: ReceivedInvoice) => void; onClose: () => void }

/** Development only: it makes a made-up invoice arrive. */
export function SimulateReceivedModal({ companyId, onReceived, onClose }: Props) {
  const [supplierId, setSupplierId] = useState('')
  const [kind, setKind] = useState<SimulatedKind>('SUPPLIES')
  const [simulate, { isLoading, error }] = useSimulateReceivedInvoiceMutation()
  const submit = async () => {
    const { data } = await simulate({ companyId, supplierId: supplierId || undefined, kind })
    if (data) onReceived(data)
  }
  return (
    <Modal open title={t('testTitle')} onClose={onClose} busy={isLoading}>
      <form style={{ display: 'grid', gap: 16 }} onSubmit={(event) => { event.preventDefault(); void submit() }}>
        <p>{t('testWarning')}</p>
        {error && <Alert variant="error">{getErrorMessage(error)}</Alert>}
        <SupplierPicker companyId={companyId} label={t('testIssuer')} emptyLabel={t('testUnknown')} currentName={null}
          value={supplierId} onChange={setSupplierId} />
        <SelectField label={t('testKind')} options={KIND_OPTIONS} value={kind} onChange={(event) => setKind(event.target.value as SimulatedKind)} />
        <Actions>
          <Button variant="secondary" onClick={onClose} disabled={isLoading}>{common('cancel')}</Button>
          <Button type="submit" loading={isLoading}>{t('receiveInvoice')}</Button>
        </Actions>
      </form>
    </Modal>
  )
}
