import { useId, useRef, type KeyboardEvent, type ReactNode } from 'react'
import { NavLink, useLocation } from 'react-router'
import styles from './Tabs.module.css'

export type TabItem = {
  /** Ruta (`/team/company`) o solo query (`?section=fiscal`, relativa a la ruta actual). */
  to: string
  label: string
  /** Fuerza el estado activo; por defecto se deduce de la ruta. Necesario cuando la pestaña es un query param. */
  active?: boolean
  /** Nombre accesible cuando el marcador agrega información (p. ej. "Fiscal (con errores)"). */
  ariaLabel?: string
  /** Indicador visual a la derecha del texto (decorativo: describirlo en `ariaLabel`). */
  marker?: ReactNode
  /** Reemplaza la entrada del historial en vez de agregar una. */
  replace?: boolean
  /** Estado de navegación que conserva la pestaña (p. ej. la URL del listado de origen). */
  state?: unknown
}

type TabsProps = {
  label: string
  items: readonly TabItem[]
  /** Botones sueltos en forma de píldora (`.cliente-pestanas` de la maqueta) en vez de una barra. */
  variant?: 'bar' | 'pills'
  children: ReactNode
}

/**
 * Pestañas enlazadas a rutas (cada una tiene URL propia y sobrevive al recargar) con el patrón ARIA de pestañas:
 * `tablist`/`tab`/`tabpanel`, foco itinerante y flechas para moverse entre pestañas.
 */
export function Tabs({ label, items, variant = 'bar', children }: TabsProps) {
  const { pathname } = useLocation()
  const baseId = useId()
  const listRef = useRef<HTMLDivElement>(null)
  const explicit = items.findIndex((item) => item.active === true)
  const activeIndex = explicit !== -1 ? explicit
    : items.findIndex((item) => item.active === undefined && (pathname === item.to || pathname.startsWith(`${item.to}/`)))

  function onKeyDown(event: KeyboardEvent<HTMLDivElement>) {
    const keys: Record<string, (i: number) => number> = {
      ArrowRight: (i) => (i + 1) % items.length,
      ArrowLeft: (i) => (i - 1 + items.length) % items.length,
      Home: () => 0,
      End: () => items.length - 1,
    }
    const move = keys[event.key]
    if (!move) return
    event.preventDefault()
    const tabs = Array.from(listRef.current?.querySelectorAll<HTMLAnchorElement>('[role="tab"]') ?? [])
    const current = tabs.indexOf(document.activeElement as HTMLAnchorElement)
    tabs[move(current === -1 ? Math.max(activeIndex, 0) : current)]?.focus()
  }

  return (
    <>
      <div ref={listRef} role="tablist" aria-label={label} className={variant === 'pills' ? styles.pills : styles.tabs} onKeyDown={onKeyDown}>
        {items.map((item, index) => {
          const selected = index === activeIndex
          return (
            <NavLink key={item.to} to={item.to} replace={item.replace} state={item.state} aria-label={item.ariaLabel} id={`${baseId}-tab-${index}`} role="tab" aria-selected={selected}
              aria-controls={`${baseId}-panel`} tabIndex={selected || (activeIndex === -1 && index === 0) ? 0 : -1}
              className={selected ? `${styles.tab} ${styles.active}` : styles.tab}>
              {item.label}
              {item.marker}
            </NavLink>
          )
        })}
      </div>
      <div role="tabpanel" id={`${baseId}-panel`} aria-labelledby={activeIndex >= 0 ? `${baseId}-tab-${activeIndex}` : undefined}>
        {children}
      </div>
    </>
  )
}
