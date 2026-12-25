import { useEffect, useId, useRef, useState } from 'react'
import { Outlet, useLocation } from 'react-router'
import { SubscriptionBanner } from '@/features/subscription/SubscriptionBanner'
import { Header } from './Header'
import { APP_MODULES } from './modules'
import { Sidebar } from './Sidebar'
import styles from './AppLayout.module.css'

/** Layout de las pantallas de la aplicación (las de onboarding usan OnboardingLayout). */
export function AppLayout() {
  const [menuOpen, setMenuOpen] = useState(false)
  const sidebarId = useId()
  const menuButtonRef = useRef<HTMLButtonElement>(null)
  // Cerrar con Escape o con el fondo devuelve el foco al botón que abrió el menú.
  const closeMenu = () => {
    setMenuOpen(false)
    menuButtonRef.current?.focus()
  }
  const { pathname } = useLocation()

  // En móvil el menú se cierra al navegar (ajuste durante el render, sin efecto) y con Escape.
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
      <Sidebar id={sidebarId} modules={APP_MODULES} open={menuOpen} onNavigate={() => setMenuOpen(false)} />
      {menuOpen && <button type="button" className={styles.scrim} aria-label="Cerrar menú" onClick={closeMenu} />}
      <div className={styles.workspace}>
        <Header modules={APP_MODULES} sidebarId={sidebarId} menuOpen={menuOpen} onToggleMenu={() => setMenuOpen((v) => !v)}
          menuButtonRef={menuButtonRef} />
        <main className={styles.main}>
          <SubscriptionBanner />
          <Outlet />
        </main>
      </div>
    </div>
  )
}
