import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { auditRangeError } from './auditRange'

beforeEach(() => {
  vi.useFakeTimers({ toFake: ['Date'] })
  vi.setSystemTime(new Date('2026-12-23T15:00:00Z'))
})
afterEach(() => { vi.useRealTimers() })

it.each([
  [undefined, undefined, null],
  [undefined, '2020-01-01', null],
  ['2026-01-01', '2026-12-31', null],
  ['2026-01-01', '2027-01-01', null],
  ['2026-01-01', '2027-01-02', 'El período no puede superar 366 días.'],
  // Without the last day, it is until today.
  ['2025-12-23', undefined, null],
  ['2025-12-22', undefined, 'El período no puede superar 366 días.'],
  ['2026-12-02', '2026-12-01', 'La fecha "Desde" debe ser anterior o igual a "Hasta".'],
])('from %s to %s: %s', (from, to, error) => {
  expect(auditRangeError(from, to)).toBe(error)
})
