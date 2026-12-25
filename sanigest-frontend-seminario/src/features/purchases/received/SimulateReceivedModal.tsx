import { useState } from 'react'
import { SupplierPicker } from '@/features/products/SupplierPicker'
import { getErrorMessage } from '@/shared/api'
import { Actions, Alert, Button, Modal } from '@/shared/ui'
import { useSimulateReceivedInvoiceMutation } from './receivedInvoicesApi'
import type { ReceivedInvoice } from './types'

type Props = { companyId: number; onReceived: (invoice: ReceivedInvoice) => void; onClose: () => void }

/** Solo desarrollo: hace llegar una factura inventada. */
export function SimulateReceivedModal({ companyId, onReceived, onClose }: Props) {
  const [supplierId, setSupplierId] = useState('')
  const [simulate, { isLoading, error }] = useSimulateReceivedInvoiceMutation()
  const submit = async () => {
    const { data } = await simulate({ companyId, supplierId: supplierId || undefined })
    if (data) onReceived(data)
  }
  return (
    <Modal open title="Simular la llegada de una factura" onClose={onClose} busy={isLoading}>
      <form style={{ display: 'grid', gap: 16 }} onSubmit={(event) => { event.preventDefault(); void submit() }}>
        <p>Solo para pruebas: la factura no existe en la DGII.</p>
        {error && <Alert variant="error">{getErrorMessage(error)}</Alert>}
        <SupplierPicker companyId={companyId} label="La emite" emptyLabel="Una empresa que no está registrada" currentName={null}
          value={supplierId} onChange={setSupplierId} />
        <Actions>
          <Button variant="secondary" onClick={onClose} disabled={isLoading}>Cancelar</Button>
          <Button type="submit" loading={isLoading}>Simular llegada</Button>
        </Actions>
      </form>
    </Modal>
  )
}
