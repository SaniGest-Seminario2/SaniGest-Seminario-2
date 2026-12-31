import { useState } from 'react'
import { useAppDispatch } from '@/shared/hooks/useAppDispatch'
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
 * Irreversible transfer for whoever makes it (they stop being OWNER): it requires typing the company's name. After a
 * 504 it is not retried; the data is reloaded so that the user can check.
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
