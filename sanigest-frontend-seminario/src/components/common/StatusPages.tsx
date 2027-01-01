import { EmptyState, PageHeader, Panel } from '@/components/ui'
import { MessageScreen } from '@/components/ui/fullPageScreens'
import { translator } from '@/shared/i18n'

const t = translator('layout')

/** Pages without content of their own: no permission for this one, or an address that does not exist. */

export function NoAccessPage() {
  return (
    <>
      <PageHeader title={t('noAccess')} />
      <Panel><EmptyState title={t('noAccessText')} /></Panel>
    </>
  )
}

/** The company turned the module off. Its data stays. */
export function ModuleOffPage() {
  return (
    <>
      <PageHeader title={t('moduleOff')} />
      <Panel><EmptyState title={t('moduleOffText')} /></Panel>
    </>
  )
}

export function NotFoundPage() {
  return <MessageScreen title={t('notFound')} message={t('notFoundText')} />
}
