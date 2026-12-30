import { describe, expect, it, vi } from 'vitest'
import { toApiError } from '@/shared/api'
import { applyServerErrors } from './applyServerErrors'

type Form = { taxId: string; email: string }
const FIELDS = ['taxId', 'email'] as const

function validation(detail: string) {
  return toApiError(400, { success: false, message: 'Error de validación', data: detail })
}

describe('applyServerErrors', () => {
  it('assigns the known fields and leaves no general message', () => {
    const setError = vi.fn()
    const result = applyServerErrors<Form>(validation('taxId: Es obligatorio; email: Debe ser un correo electrónico válido'), setError, FIELDS)
    expect(result).toBeNull()
    expect(setError).toHaveBeenCalledWith('taxId', { type: 'server', message: 'Es obligatorio' }, { shouldFocus: true })
    expect(setError).toHaveBeenCalledWith('email', { type: 'server', message: 'Debe ser un correo electrónico válido' }, { shouldFocus: false })
  })

  it('returns the unknown fields as a general message, without their internal name', () => {
    const setError = vi.fn()
    const result = applyServerErrors<Form>(validation('taxId: Es obligatorio; body: El cuerpo es inválido'), setError, FIELDS)
    expect(result).toBe('El cuerpo es inválido')
    expect(setError).toHaveBeenCalledTimes(1)
  })

  it('a 400 without per-field detail (Spring) gives the general message', () => {
    const setError = vi.fn()
    const spring = toApiError(400, { timestamp: 'x', status: 400, error: 'Bad Request', path: '/companies' })
    expect(applyServerErrors<Form>(spring, setError, FIELDS)).toBe('Los datos enviados no son válidos.')
    expect(setError).not.toHaveBeenCalled()
  })

  it('other statuses and unknown values give the getErrorMessage message', () => {
    const setError = vi.fn()
    expect(applyServerErrors<Form>(toApiError(503, undefined), setError, FIELDS)).toContain('no está disponible')
    expect(applyServerErrors<Form>(new Error('x'), setError, FIELDS)).toBe('Ocurrió un error inesperado. Inténtalo de nuevo.')
    expect(setError).not.toHaveBeenCalled()
  })
})
