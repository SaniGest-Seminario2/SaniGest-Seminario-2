import { describe, expect, it } from 'vitest'
import { formatDate, formatDateTime, NO_DATE } from './formatDate'

describe('formatDateTime', () => {
  it('converts from UTC to Santo Domingo (UTC-4) in 12-hour format', () => {
    expect(formatDateTime('2026-12-15T19:45:00Z')).toBe('15/12/2026 3:45 p. m.')
    expect(formatDateTime('2026-12-15T14:03:22.123Z')).toBe('15/12/2026 10:03 a. m.')
  })

  it('crosses midnight into the previous day', () => {
    expect(formatDateTime('2026-01-01T02:30:00Z')).toBe('31/12/2025 10:30 p. m.')
  })

  it('noon and midnight are 12', () => {
    expect(formatDateTime('2026-06-01T16:00:00Z')).toBe('01/06/2026 12:00 p. m.')
    expect(formatDateTime('2026-01-01T04:30:00Z')).toBe('01/01/2026 12:30 a. m.')
  })

  it.each([null, undefined, '', 'not a date'])('returns a dash with %j', (value) => {
    expect(formatDateTime(value)).toBe(NO_DATE)
  })
})

describe('formatDate', () => {
  it('DD/MM/YYYY in Santo Domingo, even if in UTC it is already the next day', () => {
    expect(formatDate('2026-03-05T12:00:00Z')).toBe('05/03/2026')
    expect(formatDate('2026-01-01T02:30:00Z')).toBe('31/12/2025')
  })

  it.each([null, undefined, '', 'not a date'])('returns a dash with %j', (value) => {
    expect(formatDate(value)).toBe(NO_DATE)
  })
})
