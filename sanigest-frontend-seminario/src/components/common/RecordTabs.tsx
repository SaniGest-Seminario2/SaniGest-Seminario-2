import type { ReactNode } from 'react'
import { useLocation, useSearchParams } from 'react-router'
import { Button } from '@/components/ui'
import styles from './RecordTabs.module.css'
import { translator } from '@/shared/i18n'

const t = translator('common')

export type RecordTab<Id extends string> = { id: Id; label: string }

type RecordTabsProps<Id extends string> = {
  label: string
  /** The first one is the one that opens by default and does not appear in the URL. */
  tabs: readonly RecordTab<Id>[]
  children: (tab: Id) => ReactNode
}

/** Tabs of a record in `?tab=` (`.cliente-pestanas` of the mockup). An unknown value opens the first one. */
export function RecordTabs<Id extends string>({ label, tabs, children }: RecordTabsProps<Id>) {
  const { state } = useLocation()
  const [params, setParams] = useSearchParams()
  const first = tabs[0].id
  const tab = tabs.find((tab) => tab.id === params.get('tab'))?.id ?? first

  function selectTab(next: Id) {
    // Keeps the state: it carries the list's URL. It replaces, so that "back" leaves the record.
    setParams(next === first ? {} : { tab: next }, { replace: true, state })
  }

  return (
    <>
      <div className={styles.tabs} role="group" aria-label={label}>
        {tabs.map((recordTab) => (
          <Button key={recordTab.id} variant="secondary" aria-pressed={recordTab.id === tab} onClick={() => selectTab(recordTab.id)}>{recordTab.label}</Button>
        ))}
      </div>
      <div className={styles.content}>{children(tab)}</div>
    </>
  )
}

/** Label/value pair of a tab. */
export function RecordField({ label, value, empty = t('noInfo') }: { label: string; value: ReactNode; empty?: string }) {
  return (
    <div>
      <small>{label}</small>
      <strong>{value || empty}</strong>
    </div>
  )
}
