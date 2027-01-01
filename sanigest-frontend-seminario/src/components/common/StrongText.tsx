import { Fragment, type ReactNode } from 'react'

/** Text with parts in bold (or as `as` says: a link; `index` counts the parts) between `**`: that way a translated sentence is still a single key. */
export function StrongText({ children, as = (text) => <strong>{text}</strong> }: { children: string; as?: (text: string, index: number) => ReactNode }) {
  return children.split('**').map((part, index) => (index % 2 ? <Fragment key={index}>{as(part, (index - 1) / 2)}</Fragment> : part))
}
