import type { HTMLAttributes, ReactNode } from 'react'
import styles from './ui.module.css'

type PanelProps = HTMLAttributes<HTMLElement> & { children: ReactNode; as?: 'section' | 'article' }

export function Panel({ children, className, as: Tag = 'section', ...rest }: PanelProps) {
  return <Tag {...rest} className={[styles.panel, className].filter(Boolean).join(' ')}>{children}</Tag>
}
