import { useEffect, useState } from 'react'

const TICK_MS = 15_000

/** The current time, every 15 seconds and on returning to the tab (in the background or while suspended the timers stop). */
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
