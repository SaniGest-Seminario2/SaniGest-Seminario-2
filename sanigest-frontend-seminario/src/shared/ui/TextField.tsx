import type { InputHTMLAttributes, Ref } from 'react'
import { FormField } from './FormField'
import styles from './ui.module.css'

type TextFieldProps = Omit<InputHTMLAttributes<HTMLInputElement>, 'id'> & {
  label: string
  error?: string
  hint?: string
  ref?: Ref<HTMLInputElement>
}

/** Compatible con `register` de react-hook-form (acepta `ref`, `name`, `onChange` y `onBlur`). */
export function TextField({ label, error, hint, required, ref, type = 'text', ...rest }: TextFieldProps) {
  return (
    <FormField label={label} error={error} hint={hint} required={required}>
      {(control) => <input {...rest} {...control} ref={ref} type={type} className={styles.control} />}
    </FormField>
  )
}
