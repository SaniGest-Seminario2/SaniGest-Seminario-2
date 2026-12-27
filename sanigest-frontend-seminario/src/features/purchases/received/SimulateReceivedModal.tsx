import { useState } from 'react'
import { SupplierPicker } from '@/features/products/SupplierPicker'
import { getErrorMessage } from '@/shared/api'
import { Actions, Alert, Button, Modal, SelectField } from '@/shared/ui'
import { useSimulateReceivedInvoiceMutation } from './receivedInvoicesApi'
import { SIMULATED_KIND_LABELS, SIMULATED_KINDS, type ReceivedInvoice, type SimulatedKind } from './types'

const KIND_OPTIONS = SIMULATED_KINDS.map((value) => ({ value, label: SIMULATED_KIND_LABELS[value] }))

type Props = { companyId: number; onReceived: (invoice: ReceivedInvoice) => void; onClose: () => void }

/** Solo desarrollo: hace llegar una factura inventada. */
export function SimulateReceivedModal({ companyId, onReceived, onClose }: Props) {
  const [supplierId, setSupplierId] = useState('')
  const [kind, setKind] = useState<SimulatedKind>('SUPPLIES')
  const [simulate, { isLoading, error }] = useSimulateReceivedInvoiceMutation()
  const submit = async () => {
    const { data } = await simulate({ companyId, supplierId: supplierId || undefined, kind })
    if (data) onReceived(data)
  }
  return (
    <Modal open title="Recibir una factura de prueba" onClose={onClose} busy={isLoading}>
      <form style={{ display: 'grid', gap: 16 }} onSubmit={(event) => { event.preventDefault(); void submit() }}>
        <p>Ambiente de pruebas: la factura no existe en la DGII.</p>
        {error && <Alert variant="error">{getErrorMessage(error)}</Alert>}
        <SupplierPicker companyId={companyId} label="La emite" emptyLabel="Una empresa que no está registrada" currentName={null}
          value={supplierId} onChange={setSupplierId} />
        <SelectField label="Qué factura" options={KIND_OPTIONS} value={kind} onChange={(event) => setKind(event.target.value as SimulatedKind)} />
        <Actions>
          <Button variant="secondary" onClick={onClose} disabled={isLoading}>Cancelar</Button>
          <Button type="submit" loading={isLoading}>Recibir factura</Button>
        </Actions>
      </form>
    </Modal>
  )
}
