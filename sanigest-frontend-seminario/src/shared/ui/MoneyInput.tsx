import { useState, type Ref } from 'react'
import { formatMoneyAmount, normalizeMoney, sanitizeMoneyDraft } from '@/shared/lib/money'
import { FormField } from './FormField'
import styles from './ui.module.css'

type MoneyInputProps = {
  label: string
  /** String decimal normalizado (`"1234.56"`): nunca un `number`. */
  value: string
  onChange: (value: string) => void
  onBlur?: () => void
  name?: string
  error?: string
  hint?: string
  required?: boolean
  disabled?: boolean
  /**
   * Prefijo visual "RD$" dentro del campo. En `false` se ve como un input simple (la moneda va en la etiqueta) y un
   * monto en cero se muestra como "0", como en la maqueta.
   */
  showPrefix?: boolean
  /** Distingue "sin escribir" (`''`) de cero, para que un monto obligatorio pueda validarse. */
  allowEmpty?: boolean
  ref?: Ref<HTMLInputElement>
}

/**
 * Monto en pesos con el prefijo visual "RD$". Mientras tiene el foco muestra lo que se escribe (`1234.5`); al salir,
 * el monto con formato es-DO (`1,234.50`). El valor que entrega es siempre el string normalizado: el texto visible es
 * solo presentación. Pensado para `Controller` de react-hook-form.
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
            // Con 0.00 se empieza vacío: así lo escrito no queda detrás de los ceros.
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
