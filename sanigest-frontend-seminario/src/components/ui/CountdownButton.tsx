import type { ReactNode } from 'react'
import { useNow } from '@/hooks/common/useNow'
import { Button } from './Button'

type Props = {
  /** Moment from which the button is enabled. */
  availableAt: Date
  /** Prefix of the countdown: "Reenviar en" → "Reenviar en 0:42". */
  waitingLabel: string
  onClick: () => void
  className?: string
  children: ReactNode
}

function formatRemaining(milliseconds: number): string {
  const total = Math.ceil(milliseconds / 1000)
  return `${Math.floor(total / 60)}:${String(total % 60).padStart(2, '0')}`
}

/** Secondary button disabled until `availableAt`, with the countdown in the text. */
export function CountdownButton({ availableAt, waitingLabel, onClick, className, children }: Props) {
  const now = useNow(1000)
  const remaining = availableAt.getTime() - now.getTime()
  if (remaining > 0) {
    return <Button variant="secondary" className={className} disabled>{`${waitingLabel} ${formatRemaining(remaining)}`}</Button>
  }
  return <Button variant="secondary" className={className} onClick={onClick}>{children}</Button>
}
