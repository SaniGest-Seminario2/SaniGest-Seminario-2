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
  /** With an action in progress it is not closed (neither with Escape nor with the ×): closing it does not cancel it on the server. */
  busy?: boolean
  /** Element to focus on opening; by default, the body's first control. */
  initialFocusRef?: RefObject<HTMLElement | null>
  footer?: ReactNode
  wide?: boolean
  /** Class of the `<dialog>`, for a width of its own. */
  className?: string
  children: ReactNode
}

const FOCUSABLE = 'input:not([disabled]), select:not([disabled]), textarea:not([disabled]), button:not([disabled]), [href], [tabindex]:not([tabindex="-1"])'

/**
 * Modal dialog on the native `<dialog>`: `showModal()` provides the inert backdrop and the browser's focus trap.
 * Here the initial focus, the controlled Escape (it respects `busy`) and the return of the focus to the element that
 * opened it are added.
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

  // If the modal is unmounted while open (e.g. when navigating), the focus still returns to whoever opened it.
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
        // Canceling the picker of an `<input type="file">` also emits `cancel`, and it bubbles up to here: it is not closing the
        // dialog.
        if (event.target !== event.currentTarget) return
        // The browser's Escape: here it is decided whether it is closed, so as to respect `busy` and keep `open` as the source of
        // truth.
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
