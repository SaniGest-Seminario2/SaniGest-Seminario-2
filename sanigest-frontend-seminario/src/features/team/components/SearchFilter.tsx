import { useEffect, useState } from 'react'

const DEBOUNCE_MS = 400

type Props = {
  /** Valor aplicado (el de la URL). */
  value: string
  onChange: (value: string) => void
  label: string
  placeholder?: string
  maxLength: number
}

/**
 * Buscador con debounce: el filtro es del servidor y no conviene una consulta por tecla. Recorta espacios antes de
 * aplicar; si la URL cambia desde fuera (atrás/adelante), el texto se sincroniza con ella.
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
      value={text} onChange={(e) => setText(e.target.value)} />
  )
}
