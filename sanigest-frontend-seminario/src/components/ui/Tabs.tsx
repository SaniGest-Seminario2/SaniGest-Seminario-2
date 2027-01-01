import { useId, useRef, type KeyboardEvent, type ReactNode } from 'react'
import { NavLink, useLocation } from 'react-router'
import styles from './Tabs.module.css'

export type TabItem = {
  /** Route (`/team/company`) or only query (`?section=fiscal`, relative to the current route). */
  to: string
  label: string
  /** Forces the active state; by default it is deduced from the route. Necessary when the tab is a query param. */
  active?: boolean
  /** Accessible name when the marker adds information (e.g. "Fiscal (con errores)"). */
  ariaLabel?: string
  /** Visual indicator to the right of the text (decorative: describe it in `ariaLabel`). */
  marker?: ReactNode
  /** Replaces the history entry instead of adding one. */
  replace?: boolean
  /** Navigation state the tab keeps (e.g. the URL of the list it came from). */
  state?: unknown
}

type TabsProps = {
  label: string
  items: readonly TabItem[]
  /** Loose pill-shaped buttons (`.cliente-pestanas` of the mockup) instead of a bar. */
  variant?: 'bar' | 'pills'
  children: ReactNode
}

/**
 * Tabs linked to routes (each one has its own URL and survives reloading) with the ARIA tabs pattern:
 * `tablist`/`tab`/`tabpanel`, roving focus and arrows to move among tabs.
 */
export function Tabs({ label, items, variant = 'bar', children }: TabsProps) {
  const { pathname } = useLocation()
  const baseId = useId()
  const listRef = useRef<HTMLDivElement>(null)
  const explicit = items.findIndex((item) => item.active === true)
  const activeIndex = explicit !== -1 ? explicit
    : items.findIndex((item) => item.active === undefined && (pathname === item.to || pathname.startsWith(`${item.to}/`)))

  function onKeyDown(event: KeyboardEvent<HTMLDivElement>) {
    const keys: Record<string, (index: number) => number> = {
      ArrowRight: (index) => (index + 1) % items.length,
      ArrowLeft: (index) => (index - 1 + items.length) % items.length,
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
