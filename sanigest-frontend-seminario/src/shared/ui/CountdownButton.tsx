import type { ReactNode } from 'react'
import { useNow } from '@/shared/hooks/useNow'
import { Button } from './Button'

type Props = {
  /** Momento a partir del cual el botón se habilita. */
  availableAt: Date
  /** Prefijo de la cuenta atrás: "Reenviar en" → "Reenviar en 0:42". */
  waitingLabel: string
  onClick: () => void
  className?: string
  children: ReactNode
}

function formatRemaining(ms: number): string {
  const total = Math.ceil(ms / 1000)
  return `${Math.floor(total / 60)}:${String(total % 60).padStart(2, '0')}`
}

/** Botón secundario deshabilitado hasta `availableAt`, con la cuenta atrás en el texto. */
export function CountdownButton({ availableAt, waitingLabel, onClick, className, children }: Props) {
  const now = useNow(1000)
  const remaining = availableAt.getTime() - now.getTime()
  if (remaining > 0) {
    return <Button variant="secondary" className={className} disabled>{`${waitingLabel} ${formatRemaining(remaining)}`}</Button>
  }
  return <Button variant="secondary" className={className} onClick={onClick}>{children}</Button>
}
