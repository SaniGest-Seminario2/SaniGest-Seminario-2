import { EmptyState, PageHeader, Panel } from '@/shared/ui'
import { MessageScreen } from '@/shared/ui/screens'
import { translator } from '@/shared/i18n'

const t = translator('layout')

/** Minimal pages inside AppLayout; they are replaced as each module is migrated. */

export function NoAccessPage() {
  return (
    <>
      <PageHeader title={t('noAccess')} />
      <Panel><EmptyState title={t('noAccessText')} /></Panel>
    </>
  )
}

export function NotFoundPage() {
  return <MessageScreen title={t('notFound')} message={t('notFoundText')} />
}
