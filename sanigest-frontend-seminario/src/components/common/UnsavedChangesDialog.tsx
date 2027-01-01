import { useEffect, useState } from 'react'
import { useBlocker } from 'react-router'
import { isLeaveConfirmed, registerUnsavedGuard } from '@/shared/lib/unsavedChanges'
import { ConfirmDialog } from '@/components/ui'
import { translator } from '@/shared/i18n'

const t = translator('common')

/** With `when`, it asks for confirmation before leaving the route: "Cancelar", the menu, back or changing company. */
export function UnsavedChangesDialog({ when }: { when: boolean }) {
  const blocker = useBlocker(({ currentLocation, nextLocation }) =>
    when && currentLocation.pathname !== nextLocation.pathname && !isLeaveConfirmed(nextLocation.state))
  // Pending action that is not a navigation (changing company).
  const [pending, setPending] = useState<(() => void) | null>(null)

  useEffect(() => {
    if (!when) return
    return registerUnsavedGuard((action) => setPending(() => action))
  }, [when])

  return (
    <ConfirmDialog open={blocker.state === 'blocked' || pending !== null} title={t('discardTitle')} danger
      description={<p>{t('discardDescription')}</p>}
      confirmLabel={t('discard')} cancelLabel={t('keepEditing')}
      onConfirm={() => {
        setPending(null)
        if (pending) pending()
        else blocker.proceed?.()
      }}
      onCancel={() => {
        setPending(null)
        blocker.reset?.()
      }} />
  )
}
