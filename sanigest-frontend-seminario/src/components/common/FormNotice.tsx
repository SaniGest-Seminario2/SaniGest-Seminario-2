import type { ReactNode } from 'react'

const scrollIntoView = (element: HTMLElement | null) => element?.scrollIntoView?.({ block: 'nearest' })

/** General notice of a long form: when it appears it scrolls into view, because the save button is at the bottom. */
export function FormNotice({ children }: { children: ReactNode }) {
  return children ? <div ref={scrollIntoView}>{children}</div> : null
}
