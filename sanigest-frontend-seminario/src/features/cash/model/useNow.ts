import { useEffect, useState } from 'react'

const TICK_MS = 15_000

/** La hora actual, cada 15 segundos y al volver a la pestaña (en segundo plano o en suspensión los temporizadores paran). */
export function useNow(): number {
  const [now, setNow] = useState(() => Date.now())
  useEffect(() => {
    const update = () => setNow(Date.now())
    const timer = setInterval(update, TICK_MS)
    document.addEventListener('visibilitychange', update)
    return () => {
      clearInterval(timer)
      document.removeEventListener('visibilitychange', update)
    }
  }, [])
  return now
}
