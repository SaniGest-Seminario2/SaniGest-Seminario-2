import { useId, useRef, type KeyboardEvent, type ReactNode } from 'react'
import { NavLink, useLocation } from 'react-router'
import styles from './Tabs.module.css'

export type TabItem = { to: string; label: string }

type TabsProps = { label: string; items: readonly TabItem[]; children: ReactNode }

/**
 * Pestañas enlazadas a rutas (cada una tiene URL propia y sobrevive al recargar) con el patrón ARIA de pestañas:
 * `tablist`/`tab`/`tabpanel`, foco itinerante y flechas para moverse entre pestañas.
 */
export function Tabs({ label, items, children }: TabsProps) {
  const { pathname } = useLocation()
  const baseId = useId()
  const listRef = useRef<HTMLDivElement>(null)
  const activeIndex = items.findIndex((item) => pathname === item.to || pathname.startsWith(`${item.to}/`))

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
      <div ref={listRef} role="tablist" aria-label={label} className={styles.tabs} onKeyDown={onKeyDown}>
        {items.map((item, index) => {
          const selected = index === activeIndex
          return (
            <NavLink key={item.to} to={item.to} id={`${baseId}-tab-${index}`} role="tab" aria-selected={selected}
              aria-controls={`${baseId}-panel`} tabIndex={selected || (activeIndex === -1 && index === 0) ? 0 : -1}
              className={selected ? `${styles.tab} ${styles.active}` : styles.tab}>
              {item.label}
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
