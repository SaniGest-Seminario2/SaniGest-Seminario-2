import { useState } from 'react'
import { useAppDispatch } from '@/app/hooks'
import { ConfirmDialog } from '@/shared/ui'
import { teamApi, useTransferOwnershipMutation } from '../api/teamApi'
import { transferError } from '../model/teamErrors'

type Props = {
  open: boolean
  companyId: number
  companyName: string
  newOwnerUserId: string
  newOwnerLabel: string
  onClose: () => void
  onTransferred: () => void
}

/**
 * Transferencia irreversible para quien la hace (deja de ser OWNER): exige escribir el nombre de la empresa. Tras un
 * 504 no se reintenta; se recargan los datos para que el usuario verifique.
 */
export function TransferOwnershipDialog({ open, companyId, companyName, newOwnerUserId, newOwnerLabel, onClose, onTransferred }: Props) {
  const dispatch = useAppDispatch()
  const [transfer, { isLoading }] = useTransferOwnershipMutation()
  const [error, setError] = useState<string | null>(null)

  async function onConfirm() {
    setError(null)
    try {
      await transfer({ companyId, newOwnerUserId }).unwrap()
      onTransferred()
    } catch (caught) {
      const mapped = transferError(caught)
      setError(mapped.message)
      if (mapped.refresh) dispatch(teamApi.util.invalidateTags(['Member', 'Company', 'Permissions']))
    }
  }

  return (
    <ConfirmDialog
      open={open}
      title="Transferir propiedad"
      description={<>
        <p>Vas a transferir la propiedad de <strong>{companyName}</strong> a <strong>{newOwnerLabel}</strong>.</p>
        <p>Dejarás de ser el propietario y pasarás a ser Administrador. Esta acción no se puede deshacer por tu cuenta.</p>
      </>}
      confirmLabel="Transferir propiedad"
      danger
      confirmText={companyName}
      loading={isLoading}
      error={error}
      onConfirm={() => void onConfirm()}
      onCancel={() => { setError(null); onClose() }}
    />
  )
}
