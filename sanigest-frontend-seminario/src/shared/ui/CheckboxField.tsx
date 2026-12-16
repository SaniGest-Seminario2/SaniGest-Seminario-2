import type { InputHTMLAttributes, Ref } from 'react'
import styles from './ui.module.css'

type CheckboxFieldProps = Omit<InputHTMLAttributes<HTMLInputElement>, 'type'> & {
  label: string
  ref?: Ref<HTMLInputElement>
}

/** Casilla con su texto en línea (`sg-check`), compatible con `register` de react-hook-form. */
export function CheckboxField({ label, ref, className, ...rest }: CheckboxFieldProps) {
  return (
    <label className={[styles.check, className].filter(Boolean).join(' ')}>
      <input {...rest} ref={ref} type="checkbox" />
      <span>{label}</span>
    </label>
  )
}
