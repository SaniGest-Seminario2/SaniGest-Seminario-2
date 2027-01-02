import { useState } from 'react'
import { translator } from '@/shared/i18n'
import { Button, TextField } from '@/components/ui'
import { isSerial, parseSerials } from '@/services/inventory/serials'
import styles from './Serials.module.css'

const t = translator('inventory')
const server = translator('server')

/** How many of the ones that can be chosen are in view: typing part of one finds the rest. */
const IN_VIEW = 8

export type SerialsFieldProps = {
  label: string
  value: readonly string[]
  onChange: (serials: string[]) => void
  /** Units of the line: how many are missing is in view. */
  quantity?: string
  /** The ones that can be chosen. Without it, any. */
  options?: readonly string[]
  /** There are more than those of `options`: the server checks the others. */
  partial?: boolean
  hint?: string
  error?: string
  required?: boolean
  disabled?: boolean
}

/** Serial numbers of a line: with a scanner (each one ends with Enter), pasting a list, or choosing them. */
export function SerialsField({ label, value, onChange, quantity, options, partial = false, hint, error, required, disabled }: SerialsFieldProps) {
  const [text, setText] = useState('')
  const [problem, setProblem] = useState<string | null>(null)
  const typed = text.trim().toUpperCase()
  const left = options?.filter((serial) => !value.includes(serial)) ?? []
  const found = left.filter((serial) => serial.includes(typed))

  function addSerials(entered: string) {
    const next = [...value]
    const problems: string[] = []
    for (const serial of parseSerials(entered)) {
      if (!isSerial(serial)) problems.push(`${serial}: ${server('invalidSerial')}`)
      else if (next.includes(serial)) problems.push(server('serialRepeated', { serial }))
      else if (options && !partial && !options.includes(serial)) problems.push(t('serialNotListed', { serial }))
      else next.push(serial)
    }
    // It is emptied even if it is rejected: the scanner sends the next one right away.
    setText('')
    setProblem(problems.length > 0 ? problems.join('. ') : null)
    if (next.length > value.length) onChange(next)
  }
  function removeSerial(serial: string) {
    setProblem(null)
    onChange(value.filter((other) => other !== serial))
  }

  const count = quantity === undefined ? t('serialCount', { count: value.length }) : t('serialCountOf', { count: value.length, quantity: quantity.trim() || '0' })
  return (
    <div className={styles.field}>
      <TextField label={label} required={required} disabled={disabled} autoComplete="off" autoCapitalize="characters" spellCheck={false}
        placeholder={t('serialPlaceholder')} value={text} hint={[count, hint].filter(Boolean).join('. ')} error={[problem, error].filter(Boolean).join('. ') || undefined}
        onChange={(event) => { setText(event.target.value); setProblem(null) }}
        onKeyDown={(event) => {
          if (event.key !== 'Enter') return
          // It adds the serial, it does not send the form.
          event.preventDefault()
          addSerials(text)
        }}
        onPaste={(event) => {
          const pasted = event.clipboardData.getData('text')
          if (parseSerials(pasted).length < 2) return
          event.preventDefault()
          addSerials(pasted)
        }}
        // What was typed without Enter is not lost, except if it is only part of one of the list.
        onBlur={() => { if (typed && (found.length === 0 || found.includes(typed))) addSerials(text) }} />
      {value.length > 0 && (
        <ul className={styles.serials} aria-label={t('serialsChosen', { label })}>
          {value.map((serial) => (
            <li key={serial}>
              {serial}
              <button type="button" disabled={disabled} aria-label={t('removeSerial', { serial })} onClick={() => removeSerial(serial)}>×</button>
            </li>
          ))}
        </ul>
      )}
      {!disabled && found.length > 0 && (
        <div className={styles.options} role="group" aria-label={t('serialsToChooseOf', { label })}>
          <span>{t('serialsToChoose')}</span>
          {found.slice(0, IN_VIEW).map((serial) => <Button key={serial} variant="secondary" onClick={() => addSerials(serial)}>{serial}</Button>)}
          {found.length > IN_VIEW && <span>{t('moreSerials', { count: found.length - IN_VIEW })}</span>}
        </div>
      )}
    </div>
  )
}
