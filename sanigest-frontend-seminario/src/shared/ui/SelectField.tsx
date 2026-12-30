import type { Ref, SelectHTMLAttributes } from 'react'
import { FormField } from './FormField'
import styles from './ui.module.css'

/** `disabled`: it is seen but cannot be chosen (explain the reason in the field's `hint`). */
export type SelectOption = { value: string; label: string; disabled?: boolean }

type SelectFieldProps = Omit<SelectHTMLAttributes<HTMLSelectElement>, 'id' | 'children'> & {
  label: string
  options: readonly SelectOption[]
  error?: string
  hint?: string
  ref?: Ref<HTMLSelectElement>
}

export function SelectField({ label, options, error, hint, required, ref, ...rest }: SelectFieldProps) {
  return (
    <FormField label={label} error={error} hint={hint} required={required}>
      {(control) => (
        <select {...rest} {...control} ref={ref} className={styles.control}>
          {options.map((o) => <option key={o.value} value={o.value} disabled={o.disabled}>{o.label}</option>)}
        </select>
      )}
    </FormField>
  )
}
