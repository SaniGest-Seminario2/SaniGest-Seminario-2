import type { SelectOption } from '@/shared/lib/uiTypes'
import type { Ref, SelectHTMLAttributes } from 'react'
import { FormField } from './FormField'
import styles from './ui.module.css'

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
          {options.map((choice) => <option key={choice.value} value={choice.value} disabled={choice.disabled}>{choice.label}</option>)}
        </select>
      )}
    </FormField>
  )
}
