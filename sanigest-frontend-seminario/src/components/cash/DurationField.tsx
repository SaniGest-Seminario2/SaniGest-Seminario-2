import { FormField } from '@/components/ui'
import { parseHours, plusHours, relativeTime } from '@/services/cash/sessionTime'
import styles from './Cash.module.css'
import { translator } from '@/shared/i18n'

const t = translator('cash')

type Props = {
  label: string
  /** What was typed: it may not be a valid duration. */
  value: string
  max: number
  /** Instant the hours are added to. */
  from: number
  now: number
  error?: string
  onChange: (value: string) => void
}

/** Hours with a slider and an input box in sync, and the time at which the shift will expire. */
export function DurationField({ label, value, max, from, now, error, onChange }: Props) {
  const hours = parseHours(value, max)
  return (
    <FormField label={label} required error={error}
      hint={hours === null ? undefined : t('expiresHint', { when: relativeTime(plusHours(from, hours), now) })}>
      {(control) => (
        <div className={styles.duration}>
          <input type="range" min={1} max={max} step={1} value={hours ?? 1} aria-label={t('slider', { label })}
            aria-valuetext={t('hours', { count: hours ?? 1 })} onChange={(event) => onChange(event.target.value)} />
          <input {...control} type="number" inputMode="numeric" min={1} max={max} step={1} value={value}
            onChange={(event) => onChange(event.target.value)} />
        </div>
      )}
    </FormField>
  )
}
