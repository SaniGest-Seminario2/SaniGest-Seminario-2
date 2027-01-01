import { useState, type Ref } from 'react'
import { formatMoneyAmount, normalizeMoney, sanitizeMoneyDraft } from '@/shared/lib/money'
import { FormField } from './FormField'
import styles from './ui.module.css'

type MoneyInputProps = {
  label: string
  /** Normalized decimal string (`"1234.56"`): never a `number`. */
  value: string
  onChange: (value: string) => void
  onBlur?: () => void
  name?: string
  error?: string
  hint?: string
  required?: boolean
  disabled?: boolean
  /**
   * Visual prefix "RD$" inside the field. With `false` it looks like a simple input (the currency goes in the
   * label) and an amount of zero is shown as "0", as in the mockup.
   */
  showPrefix?: boolean
  /** Tells "not typed" (`''`) apart from zero, so that a required amount can be validated. */
  allowEmpty?: boolean
  ref?: Ref<HTMLInputElement>
}

/**
 * Amount in pesos with the visual prefix "RD$". While it has the focus it shows what is typed (`1234.5`); on leaving,
 * the amount in es-DO format (`1,234.50`). The value it delivers is always the normalized string: the visible text is
 * only presentation. Meant for react-hook-form's `Controller`.
 */
export function MoneyInput({ label, value, onChange, onBlur, name, error, hint, required, disabled, showPrefix = true,
  allowEmpty = false, ref }: MoneyInputProps) {
  const [draft, setDraft] = useState<string | null>(null)
  const display = draft ?? (allowEmpty && value === '' ? '' : !showPrefix && value === '0.00' ? '0' : formatMoneyAmount(value))
  return (
    <FormField label={label} error={error} hint={hint} required={required}>
      {(control) => (
        <div className={showPrefix ? styles.money : undefined}>
          {showPrefix && <span className={styles.moneyPrefix} aria-hidden="true">RD$</span>}
          <input {...control} ref={ref} name={name} type="text" placeholder="0.00" inputMode="decimal" autoComplete="off"
            className={showPrefix ? `${styles.control} ${styles.moneyControl}` : styles.control} disabled={disabled} value={display}
            // With 0.00 it starts empty: that way what is typed does not end up behind the zeros.
            onFocus={() => setDraft(value === '0.00' ? '' : value)}
            onChange={(event) => {
              const next = sanitizeMoneyDraft(event.target.value)
              setDraft(next)
              onChange(allowEmpty && next === '' ? '' : normalizeMoney(next) ?? '0.00')
            }}
            onBlur={() => {
              setDraft(null)
              onBlur?.()
            }} />
        </div>
      )}
    </FormField>
  )
}
