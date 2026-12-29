import { faXmark } from '@fortawesome/free-solid-svg-icons'
import { useEffect, useId, useRef, type ReactNode, type RefObject } from 'react'
import { Icon } from './Icon'
import styles from './Modal.module.css'
import { translator } from '@/shared/i18n'

const t = translator('common')

type ModalProps = {
  open: boolean
  title: string
  onClose: () => void
  /** Con una acción en curso no se cierra (ni con Escape, ni con la ×): cerrarla no la cancela en el servidor. */
  busy?: boolean
  /** Elemento a enfocar al abrir; por defecto, el primer control del cuerpo. */
  initialFocusRef?: RefObject<HTMLElement | null>
  footer?: ReactNode
  wide?: boolean
  /** Clase del `<dialog>`, para un ancho propio. */
  className?: string
  children: ReactNode
}

const FOCUSABLE = 'input:not([disabled]), select:not([disabled]), textarea:not([disabled]), button:not([disabled]), [href], [tabindex]:not([tabindex="-1"])'

/**
 * Diálogo modal sobre `<dialog>` nativo: `showModal()` aporta el fondo inerte y la trampa de foco del navegador.
 * Aquí se añaden el foco inicial, Escape controlado (respeta `busy`) y la devolución del foco al elemento que lo abrió.
 */
export function Modal({ open, title, onClose, busy = false, initialFocusRef, footer, wide = false, className, children }: ModalProps) {
  const dialogRef = useRef<HTMLDialogElement>(null)
  const bodyRef = useRef<HTMLDivElement>(null)
  const returnFocusRef = useRef<HTMLElement | null>(null)
  const titleId = useId()

  useEffect(() => {
    const dialog = dialogRef.current
    if (!dialog) return
    if (open && !dialog.open) {
      returnFocusRef.current = document.activeElement instanceof HTMLElement ? document.activeElement : null
      dialog.showModal()
      const target = initialFocusRef?.current
        ?? bodyRef.current?.querySelector<HTMLElement>(FOCUSABLE)
        ?? dialog.querySelector<HTMLElement>(FOCUSABLE)
      target?.focus()
    } else if (!open && dialog.open) {
      dialog.close()
      returnFocusRef.current?.focus()
      returnFocusRef.current = null
    }
  }, [open, initialFocusRef])

  // Si el modal se desmonta abierto (p. ej. al navegar), el foco vuelve igualmente a quien lo abrió.
  useEffect(() => () => {
    returnFocusRef.current?.focus()
  }, [])

  function requestClose() {
    if (!busy) onClose()
  }

  return (
    <dialog
      ref={dialogRef}
      className={[styles.dialog, wide ? styles.wide : '', className].filter(Boolean).join(' ')}
      aria-labelledby={titleId}
      onCancel={(event) => {
        // Cancelar el selector de un `<input type="file">` también emite `cancel`, y sube hasta aquí: no es cerrar el diálogo.
        if (event.target !== event.currentTarget) return
        // Escape del navegador: se decide aquí si se cierra, para respetar `busy` y mantener `open` como fuente de verdad.
        event.preventDefault()
        requestClose()
      }}
      onKeyDown={(event) => {
        if (event.key === 'Escape') {
          event.preventDefault()
          requestClose()
        }
      }}
    >
      {open && (
        <>
          <div className={styles.header}>
            <h2 id={titleId}>{title}</h2>
            <button type="button" className={styles.close} onClick={requestClose} disabled={busy} aria-label={t('close')}><Icon icon={faXmark} /></button>
          </div>
          <div ref={bodyRef} className={styles.body}>{children}</div>
          {footer && <div className={styles.footer}>{footer}</div>}
        </>
      )}
    </dialog>
  )
}
