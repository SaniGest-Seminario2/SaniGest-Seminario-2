import { useEffect, useState } from 'react'

/**
 * La hora actual, refrescada cada `intervalMs`. Las reglas que dependen del tiempo reciben `now` en lugar de llamar a
 * `new Date()`, para que los tests las controlen con fake timers.
 */
export function useNow(intervalMs: number): Date {
  const [now, setNow] = useState(() => new Date(Date.now()))
  useEffect(() => {
    const id = setInterval(() => setNow(new Date(Date.now())), intervalMs)
    return () => clearInterval(id)
  }, [intervalMs])
  return now
}
