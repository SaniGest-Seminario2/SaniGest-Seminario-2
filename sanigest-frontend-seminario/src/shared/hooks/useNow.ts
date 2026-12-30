import { useEffect, useState } from 'react'

/**
 * The current time, refreshed every `intervalMs`. The rules that depend on time receive `now` instead of calling
 * `new Date()`, so that the tests control them with fake timers.
 */
export function useNow(intervalMs: number): Date {
  const [now, setNow] = useState(() => new Date(Date.now()))
  useEffect(() => {
    const id = setInterval(() => setNow(new Date(Date.now())), intervalMs)
    return () => clearInterval(id)
  }, [intervalMs])
  return now
}
