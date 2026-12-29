import type { ReactNode } from 'react'
import { useLocation, useSearchParams } from 'react-router'
import { Button } from '@/shared/ui'
import styles from './RecordTabs.module.css'
import { translator } from '@/shared/i18n'

const t = translator('common')

export type RecordTab<Id extends string> = { id: Id; label: string }

type RecordTabsProps<Id extends string> = {
  label: string
  /** La primera es la que se abre por defecto y no aparece en la URL. */
  tabs: readonly RecordTab<Id>[]
  children: (tab: Id) => ReactNode
}

/** Pestañas de una ficha en `?tab=` (`.cliente-pestanas` de la maqueta). Un valor desconocido abre la primera. */
export function RecordTabs<Id extends string>({ label, tabs, children }: RecordTabsProps<Id>) {
  const { state } = useLocation()
  const [params, setParams] = useSearchParams()
  const first = tabs[0].id
  const tab = tabs.find((t) => t.id === params.get('tab'))?.id ?? first

  function selectTab(next: Id) {
    // Conserva el estado: lleva la URL del listado. Reemplaza, para que "atrás" salga de la ficha.
    setParams(next === first ? {} : { tab: next }, { replace: true, state })
  }

  return (
    <>
      <div className={styles.tabs} role="group" aria-label={label}>
        {tabs.map((t) => (
          <Button key={t.id} variant="secondary" aria-pressed={t.id === tab} onClick={() => selectTab(t.id)}>{t.label}</Button>
        ))}
      </div>
      <div className={styles.content}>{children(tab)}</div>
    </>
  )
}

/** Par etiqueta/valor de una pestaña. */
export function RecordField({ label, value, empty = t('noInfo') }: { label: string; value: ReactNode; empty?: string }) {
  return (
    <div>
      <small>{label}</small>
      <strong>{value || empty}</strong>
    </div>
  )
}
