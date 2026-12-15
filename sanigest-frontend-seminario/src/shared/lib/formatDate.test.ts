import { describe, expect, it } from 'vitest'
import { formatDate, formatDateTime, NO_DATE } from './formatDate'

describe('formatDateTime', () => {
  it('convierte de UTC a Santo Domingo (UTC-4) en 12 horas', () => {
    expect(formatDateTime('2026-12-15T19:45:00Z')).toBe('15/12/2026 3:45 p. m.')
    expect(formatDateTime('2026-12-15T14:03:22.123Z')).toBe('15/12/2026 10:03 a. m.')
  })

  it('cruza la medianoche hacia el día anterior', () => {
    expect(formatDateTime('2026-01-01T02:30:00Z')).toBe('31/12/2025 10:30 p. m.')
  })

  it('mediodía y medianoche son las 12', () => {
    expect(formatDateTime('2026-06-01T16:00:00Z')).toBe('01/06/2026 12:00 p. m.')
    expect(formatDateTime('2026-01-01T04:30:00Z')).toBe('01/01/2026 12:30 a. m.')
  })

  it.each([null, undefined, '', 'no es fecha'])('devuelve un guion con %j', (value) => {
    expect(formatDateTime(value)).toBe(NO_DATE)
  })
})

describe('formatDate', () => {
  it('DD/MM/AAAA en Santo Domingo, aunque en UTC ya sea el día siguiente', () => {
    expect(formatDate('2026-03-05T12:00:00Z')).toBe('05/03/2026')
    expect(formatDate('2026-01-01T02:30:00Z')).toBe('31/12/2025')
  })

  it.each([null, undefined, '', 'no es fecha'])('devuelve un guion con %j', (value) => {
    expect(formatDate(value)).toBe(NO_DATE)
  })
})
