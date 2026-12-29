import { FormField } from '@/shared/ui'
import { parseHours, plusHours, relativeTime } from './model/sessionTime'
import styles from './Cash.module.css'
import { translator } from '@/shared/i18n'

const t = translator('cash')

type Props = {
  label: string
  /** Lo escrito: puede no ser una duración válida. */
  value: string
  max: number
  /** Instante al que se suman las horas. */
  from: number
  now: number
  error?: string
  onChange: (value: string) => void
}

/** Horas con un control deslizante y una casilla sincronizados, y la hora a la que vencerá el turno. */
export function DurationField({ label, value, max, from, now, error, onChange }: Props) {
  const hours = parseHours(value, max)
  return (
    <FormField label={label} required error={error}
      hint={hours === null ? undefined : t('expiresHint', { when: relativeTime(plusHours(from, hours), now) })}>
      {(control) => (
        <div className={styles.duration}>
          <input type="range" min={1} max={max} step={1} value={hours ?? 1} aria-label={t('slider', { label })}
            aria-valuetext={t('hours', { count: hours ?? 1 })} onChange={(e) => onChange(e.target.value)} />
          <input {...control} type="number" inputMode="numeric" min={1} max={max} step={1} value={value}
            onChange={(e) => onChange(e.target.value)} />
        </div>
      )}
    </FormField>
  )
}
