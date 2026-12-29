import { Fragment, type ReactNode } from 'react'

/** Texto con partes en negrita (o como diga `as`: un enlace; `index` cuenta las partes) entre `**`: así una frase traducida sigue siendo una sola clave. */
export function StrongText({ children, as = (text) => <strong>{text}</strong> }: { children: string; as?: (text: string, index: number) => ReactNode }) {
  return children.split('**').map((part, i) => (i % 2 ? <Fragment key={i}>{as(part, (i - 1) / 2)}</Fragment> : part))
}
