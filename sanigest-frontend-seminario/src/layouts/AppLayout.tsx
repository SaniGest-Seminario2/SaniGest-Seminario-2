import { useEffect, useId, useRef, useState } from 'react'
import { Outlet, useLocation, useNavigationType } from 'react-router'
import { SubscriptionBanner } from '@/components/subscription/SubscriptionBanner'
import { Header } from './Header'
import { APP_MODULES, type AppModule } from './modules'
import { Sidebar } from './Sidebar'
import styles from './AppLayout.module.css'
import { translator } from '@/shared/i18n'

const t = translator('layout')

export type LayoutArea = 'company' | 'platform' | 'clients'

type AppLayoutProps = {
  modules?: readonly AppModule[]
  /** `platform` (SaniGest's owners) and `clients` (accountant of several companies): with nothing of the active company (selector, assistant, notices). */
  area?: LayoutArea
}

/** Layout of the application's screens (the onboarding ones use OnboardingLayout). */
export function AppLayout({ modules = APP_MODULES, area = 'company' }: AppLayoutProps) {
  const [menuOpen, setMenuOpen] = useState(false)
  const sidebarId = useId()
  const menuButtonRef = useRef<HTMLButtonElement>(null)
  // Closing with Escape or with the backdrop returns the focus to the button that opened the menu.
  const closeMenu = () => {
    setMenuOpen(false)
    menuButtonRef.current?.focus()
  }
  const { pathname } = useLocation()

  // Each screen starts at the top. When going back it is not touched: the browser restores the list's position.
  const navigationType = useNavigationType()
  useEffect(() => {
    if (navigationType !== 'POP' && window.scrollY > 0) window.scrollTo(0, 0)
    // Only when the screen changes: the filters and the tabs change the search, not the route.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [pathname])

  // On mobile the menu closes when navigating (adjustment during render, without an effect) and with Escape.
  const [lastPathname, setLastPathname] = useState(pathname)
  if (pathname !== lastPathname) {
    setLastPathname(pathname)
    setMenuOpen(false)
  }
  useEffect(() => {
    if (!menuOpen) return
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key !== 'Escape') return
      setMenuOpen(false)
      menuButtonRef.current?.focus()
    }
    document.addEventListener('keydown', onKeyDown)
    return () => document.removeEventListener('keydown', onKeyDown)
  }, [menuOpen])

  return (
    <div className={styles.app}>
      <Sidebar id={sidebarId} modules={modules} home={area === 'company' ? undefined : `/${area}`} open={menuOpen} onNavigate={() => setMenuOpen(false)} />
      {menuOpen && <button type="button" className={styles.scrim} aria-label={t('closeMenu')} onClick={closeMenu} />}
      <div className={styles.workspace}>
        <Header modules={modules} area={area} sidebarId={sidebarId} menuOpen={menuOpen} onToggleMenu={() => setMenuOpen((previous) => !previous)}
          menuButtonRef={menuButtonRef} />
        <main className={styles.main}>
          {area === 'company' && <SubscriptionBanner />}
          <Outlet />
        </main>
      </div>
    </div>
  )
}
