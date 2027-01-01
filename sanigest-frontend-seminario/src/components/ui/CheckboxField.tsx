import { useId, type InputHTMLAttributes, type Ref } from 'react'
import styles from './ui.module.css'

type CheckboxFieldProps = Omit<InputHTMLAttributes<HTMLInputElement>, 'type'> & {
  label: string
  error?: string
  hint?: string
  ref?: Ref<HTMLInputElement>
}

/** Checkbox with its text inline (`sg-check`), compatible with react-hook-form's `register`. */
export function CheckboxField({ label, error, hint, ref, className, ...rest }: CheckboxFieldProps) {
  const id = useId()
  const describedBy = [error && `${id}-error`, hint && `${id}-hint`].filter(Boolean).join(' ') || undefined
  return (
    <>
      <label className={[styles.check, className].filter(Boolean).join(' ')}>
        <input {...rest} ref={ref} type="checkbox" aria-invalid={error ? true : undefined} aria-describedby={describedBy} />
        <span>{label}</span>
      </label>
      {hint && <p id={`${id}-hint`} className={styles.hint}>{hint}</p>}
      {error && <p id={`${id}-error`} className={styles.error}>{error}</p>}
    </>
  )
}
