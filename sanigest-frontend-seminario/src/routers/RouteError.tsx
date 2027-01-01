import { Button, EmptyState, PageHeader, Panel } from '@/components/ui'
import { MessageScreen } from '@/components/ui/fullPageScreens'
import { translator } from '@/shared/i18n'

const t = translator('layout')

const reloadPage = () => window.location.reload()

/**
 * A screen that failed, or whose code could not be downloaded: the menu stays and any other screen can be opened. React Router
 * writes the error to the console.
 */
export function PageError() {
  return (
    <div role="alert">
      <PageHeader title={t('pageFailed')} />
      <Panel><EmptyState title={t('pageFailedText')} action={<Button onClick={reloadPage}>{t('reloadPage')}</Button>} /></Panel>
    </div>
  )
}

/** What failed is outside the screens: the menu, the session or the onboarding. */
export function AppError() {
  return <MessageScreen title={t('pageFailed')} message={t('appFailedText')} actions={<Button onClick={reloadPage}>{t('reloadPage')}</Button>} />
}
