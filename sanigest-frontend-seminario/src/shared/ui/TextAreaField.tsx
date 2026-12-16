import type { Ref, TextareaHTMLAttributes } from 'react'
import { FormField } from './FormField'
import styles from './ui.module.css'

type TextAreaFieldProps = Omit<TextareaHTMLAttributes<HTMLTextAreaElement>, 'id'> & {
  label: string
  error?: string
  hint?: string
  ref?: Ref<HTMLTextAreaElement>
}

/** Como `TextField`, compatible con `register` de react-hook-form. */
export function TextAreaField({ label, error, hint, required, ref, ...rest }: TextAreaFieldProps) {
  return (
    <FormField label={label} error={error} hint={hint} required={required}>
      {(control) => <textarea {...rest} {...control} ref={ref} className={styles.control} />}
    </FormField>
  )
}
