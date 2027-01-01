import { useEffect, useState } from 'react'

const DEBOUNCE_MS = 400

type Props = {
  /** Applied value (the URL's). */
  value: string
  onChange: (value: string) => void
  label: string
  placeholder?: string
  maxLength: number
}

/**
 * Search box with debounce: the filter belongs to the server and one query per keystroke is not a good idea. It
 * trims spaces before applying; if the URL changes from outside (back/forward), the text is synchronized with it.
 */
export function SearchFilter({ value, onChange, label, placeholder = label, maxLength }: Props) {
  const [text, setText] = useState(value)
  const [applied, setApplied] = useState(value)
  if (value !== applied) {
    setApplied(value)
    if (text.trim() !== value) setText(value)
  }
  useEffect(() => {
    if (text.trim() === value) return
    const id = setTimeout(() => onChange(text.trim()), DEBOUNCE_MS)
    return () => clearTimeout(id)
  }, [text, value, onChange])
  return (
    <input type="search" aria-label={label} placeholder={placeholder} maxLength={maxLength}
      value={text} onChange={(event) => setText(event.target.value)} />
  )
}
