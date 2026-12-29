import { useState } from 'react'
import { useAppDispatch } from '@/app/hooks'
import { StrongText } from '@/shared/components/StrongText'
import { translator } from '@/shared/i18n'
import { ConfirmDialog } from '@/shared/ui'
import { teamApi, useTransferOwnershipMutation } from '../api/teamApi'
import { transferError } from '../model/teamErrors'

const t = translator('team')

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
      title={t('transferOwnership')}
      description={<>
        <p><StrongText>{t('transferText', { company: companyName, name: newOwnerLabel })}</StrongText></p>
        <p>{t('transferWarning')}</p>
      </>}
      confirmLabel={t('transferOwnership')}
      danger
      confirmText={companyName}
      loading={isLoading}
      error={error}
      onConfirm={() => void onConfirm()}
      onCancel={() => { setError(null); onClose() }}
    />
  )
}
