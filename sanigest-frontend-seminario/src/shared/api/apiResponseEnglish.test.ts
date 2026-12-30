import { afterAll, describe, expect, it, vi } from 'vitest'
import { getErrorMessage, parseFieldErrors, toApiError } from './apiResponse'

// The language is set when the modules load: it is chosen before the `import`s.
vi.hoisted(() => {
  vi.stubEnv('VITE_FEATURE_ENGLISH', 'true')
  vi.stubGlobal('localStorage', { getItem: () => 'en-US', setItem: () => {} })
})
afterAll(() => { vi.unstubAllEnvs(); vi.unstubAllGlobals() })

const failure = (data: string | null, ...errors: unknown[]) => ({ success: false, message: 'Error de validación', data, errors })
const required = { field: 'rows[3].taxId', code: 'required', params: {}, message: 'Es obligatorio' }

describe('errores del servidor en inglés', () => {
  it('traduce cada campo con sus datos', () => {
    const error = toApiError(400, failure('rows[3].taxId: Es obligatorio; name: Debe tener como máximo 150 caracteres', required,
      { field: 'name', code: 'maxCharacters', params: { max: '150' }, message: 'Debe tener como máximo 150 caracteres' }))
    expect(error.fieldErrors).toEqual({ 'rows[3].taxId': 'Required', name: 'Must be 150 characters or fewer' })
    expect(parseFieldErrors(error.detail)).toEqual(error.fieldErrors)
    expect(error.codes).toEqual(['required', 'maxCharacters'])
    // «Required» says nothing without its field.
    expect(getErrorMessage(error)).toBe('Must be 150 characters or fewer')
  })

  it('no interpreta los datos como parte del texto', () => {
    const error = toApiError(400, failure('x', { field: 'ncf', code: 'ncfRepeated', params: { number: '{{max}} $t(required)' }, message: 'x' }))
    expect(error.fieldErrors.ncf).toBe('Already recorded for this supplier in {{max}} $t(required)')
  })

  it('muestra el texto del servidor si el código falta o no se conoce', () => {
    for (const code of [null, 'algoNuevo', 'toString']) {
      expect(toApiError(400, failure('x', { field: 'name', code, params: {}, message: 'Algo nuevo' })).fieldErrors).toEqual({ name: 'Algo nuevo' })
    }
    for (const errors of [undefined, null, 'x', [null, 3, {}]]) {
      expect(toApiError(400, { ...failure('name: Algo'), errors }).fieldErrors).toEqual({ name: 'Algo' })
    }
  })

  it('traduce el límite de solicitudes, que no trae detalle', () => {
    const message = 'Demasiadas solicitudes. Intenta de nuevo en unos segundos'
    const error = toApiError(429, { success: false, message, data: null, errors: [{ field: null, code: 'rateLimited', params: {}, message }] })
    expect(getErrorMessage(error)).toBe('Too many requests. Try again in a few seconds')
  })
})
