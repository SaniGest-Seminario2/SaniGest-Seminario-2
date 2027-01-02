import { useId, type ReactNode } from 'react'
import styles from './ui.module.css'

export type ControlProps = {
  id: string
  'aria-invalid': boolean
  'aria-describedby': string | undefined
  'aria-required': boolean | undefined
}

type FormFieldProps = {
  label: string
  error?: string
  hint?: string
  required?: boolean
  /** Receives the accessibility attributes that link the control with its label, its help and its error. */
  children: (control: ControlProps) => ReactNode
}

export function FormField({ label, error, hint, required, children }: FormFieldProps) {
  const id = useId()
  const hintId = hint ? `${id}-hint` : undefined
  const errorId = error ? `${id}-error` : undefined
  const describedBy = [errorId, hintId].filter(Boolean).join(' ') || undefined
  return (
    <div className={styles.field}>
      {/*
        Clicking the label only focuses the control: the native forwarding of the click opens a <select>'s dropdown in
        some browsers. `htmlFor` is kept for screen readers and `getByLabelText`.
      */}
      <label htmlFor={id} className={styles.label} onClick={(event) => {
        event.preventDefault()
        document.getElementById(id)?.focus()
      }}>
        {label}
        {required && <span className={styles.required} aria-hidden="true">*</span>}
      </label>
      {children({ id, 'aria-invalid': Boolean(error), 'aria-describedby': describedBy, 'aria-required': required || undefined })}
      {hint && <p id={hintId} className={styles.hint}>{hint}</p>}
      {error && <p id={errorId} className={styles.error}>{error}</p>}
    </div>
  )
}
