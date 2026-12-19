import type { ReactNode } from 'react'

const reveal = (element: HTMLElement | null) => element?.scrollIntoView?.({ block: 'nearest' })

/** Aviso general de un formulario largo: al aparecer se desplaza a la vista, porque el botón de guardar está abajo. */
export function FormNotice({ children }: { children: ReactNode }) {
  return children ? <div ref={reveal}>{children}</div> : null
}
