// @vitest-environment jsdom
import { act, render, screen } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { CountdownButton } from './CountdownButton'

beforeEach(() => {
  vi.useFakeTimers()
  vi.setSystemTime(new Date('2026-12-16T12:00:00Z'))
})
afterEach(() => vi.useRealTimers())

describe('CountdownButton', () => {
  it('cuenta hacia atrás, se habilita en cero y limpia el intervalo al desmontar', () => {
    const onClick = vi.fn()
    const { unmount } = render(
      <CountdownButton availableAt={new Date('2026-12-16T12:00:42Z')} waitingLabel="Reenviar en" onClick={onClick}>Reenviar</CountdownButton>,
    )
    const waiting = screen.getByRole('button', { name: 'Reenviar en 0:42' }) as HTMLButtonElement
    expect(waiting.disabled).toBe(true)
    act(() => { vi.advanceTimersByTime(2000) })
    expect(screen.getByRole('button', { name: 'Reenviar en 0:40' })).toBeTruthy()
    act(() => { vi.advanceTimersByTime(40_000) })
    const ready = screen.getByRole('button', { name: 'Reenviar' }) as HTMLButtonElement
    expect(ready.disabled).toBe(false)
    ready.click()
    expect(onClick).toHaveBeenCalledOnce()
    expect(vi.getTimerCount()).toBe(1)
    unmount()
    expect(vi.getTimerCount()).toBe(0)
  })
})
