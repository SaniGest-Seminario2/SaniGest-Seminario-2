import { afterAll, describe, expect, it, vi } from 'vitest'
import { getErrorMessage, parseFieldErrors, toApiError } from './apiError'

// The language is set when the modules load: it is chosen before the `import`s.
vi.hoisted(() => {
  vi.stubEnv('VITE_FEATURE_ENGLISH', 'true')
  vi.stubGlobal('localStorage', { getItem: () => 'en-US', setItem: () => {} })
})
afterAll(() => { vi.unstubAllEnvs(); vi.unstubAllGlobals() })

const createFailure = (data: string | null, ...errors: unknown[]) => ({ success: false, message: 'Error de validación', data, errors })
const required = { field: 'rows[3].taxId', code: 'required', params: {}, message: 'Es obligatorio' }

describe('server errors in English', () => {
  it('translates each field with its data', () => {
    const error = toApiError(400, createFailure('rows[3].taxId: Es obligatorio; name: Debe tener como máximo 150 caracteres', required,
      { field: 'name', code: 'maxCharacters', params: { max: '150' }, message: 'Debe tener como máximo 150 caracteres' }))
    expect(error.fieldErrors).toEqual({ 'rows[3].taxId': 'Required', name: 'Must be 150 characters or fewer' })
    expect(parseFieldErrors(error.detail)).toEqual(error.fieldErrors)
    expect(error.codes).toEqual(['required', 'maxCharacters'])
    // «Required» says nothing without its field.
    expect(getErrorMessage(error)).toBe('Must be 150 characters or fewer')
  })

  it('does not interpret the data as part of the text', () => {
    const error = toApiError(400, createFailure('x', { field: 'ncf', code: 'ncfRepeated', params: { number: '{{max}} $t(required)' }, message: 'x' }))
    expect(error.fieldErrors.ncf).toBe('Already recorded for this supplier in {{max}} $t(required)')
  })

  it('never shows the text of the server if the code is missing or unknown', () => {
    for (const code of [null, 'algoNuevo', 'toString']) {
      expect(toApiError(400, createFailure('x', { field: 'name', code, params: {}, message: 'Algo nuevo' })).fieldErrors).toEqual({ name: 'The data sent is not valid.' })
    }
    for (const errors of [undefined, null, 'x', [null, 3, {}]]) {
      expect(toApiError(400, { ...createFailure('name: Algo'), errors }).fieldErrors).toEqual({ name: 'Algo' })
    }
  })

  it('translates the request limit, which carries no detail', () => {
    const message = 'Demasiadas solicitudes. Intenta de nuevo en unos segundos'
    const error = toApiError(429, { success: false, message, data: null, errors: [{ field: null, code: 'rateLimited', params: {}, message }] })
    expect(getErrorMessage(error)).toBe('Too many requests. Try again in a few seconds')
  })
})
