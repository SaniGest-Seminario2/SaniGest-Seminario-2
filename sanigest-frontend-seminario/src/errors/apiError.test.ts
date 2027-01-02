import { describe, expect, it } from 'vitest'
import {
  type ApiError, getErrorMessage, isApiResponse, isUncertainWrite, MISMATCH_MESSAGE, parseFieldErrors, toApiError,
} from './apiError'
import { unwrapApiResponse } from '@/apis/client/apiResponse'

const GENERIC = 'No se pudo procesar la solicitud'

function errorOf(result: ReturnType<typeof unwrapApiResponse>): ApiError {
  if (!('error' in result)) throw new Error('expected an error')
  return result.error
}

describe('isApiResponse', () => {
  it('requires a boolean success and a string message', () => {
    expect(isApiResponse({ success: true, message: 'ok', data: 1 })).toBe(true)
    expect(isApiResponse({ success: 'true', message: 'ok' })).toBe(false)
    expect(isApiResponse({ success: true })).toBe(false)
    expect(isApiResponse({ timestamp: 'x', status: 400, error: 'Bad Request', path: '/companies' })).toBe(false)
    expect(isApiResponse(null)).toBe(false)
    expect(isApiResponse([])).toBe(false)
    expect(isApiResponse('<html></html>')).toBe(false)
  })
})

describe('unwrapApiResponse', () => {
  it.each([200, 201, 202])('returns data with %i', (status) => {
    expect(unwrapApiResponse(status, { success: true, message: 'ok', data: { id: 1 } })).toEqual({ data: { id: 1 } })
  })

  it('returns data: null', () => {
    expect(unwrapApiResponse(200, { success: true, message: 'ok', data: null })).toEqual({ data: null })
  })

  it('a 200 with success: false is an error', () => {
    const error = errorOf(unwrapApiResponse(200, { success: false, message: 'Falló', data: null }))
    expect(error.status).toBe(200)
    expect(error.message).toBe('Falló')
  })

  it('a 2xx without the ApiResponse format is PARSE_ERROR', () => {
    expect(errorOf(unwrapApiResponse(200, '<html></html>')).status).toBe('PARSE_ERROR')
  })

  it('a validation 400 brings fieldErrors', () => {
    const error = errorOf(
      unwrapApiResponse(400, {
        success: false,
        message: 'Error de validación',
        data: 'taxId: Es obligatorio; email: Debe ser un correo electrónico válido',
      }),
    )
    expect(error.status).toBe(400)
    expect(error.message).toBe('Error de validación')
    expect(error.fieldErrors).toEqual({ taxId: 'Es obligatorio', email: 'Debe ser un correo electrónico válido' })
  })
})

describe('parseFieldErrors', () => {
  it('splits only on the first ": "', () => {
    expect(parseFieldErrors('role: Valor no permitido. Valores: A, B')).toEqual({ role: 'Valor no permitido. Valores: A, B' })
  })

  it('accepts nested fields', () => {
    expect(parseFieldErrors('body: El cuerpo es inválido; items[0].price: Debe ser positivo')).toEqual({
      body: 'El cuerpo es inválido',
      'items[0].price': 'Debe ser positivo',
    })
  })

  it('keeps the first message of a repeated field', () => {
    expect(parseFieldErrors('email: Es obligatorio; email: Debe ser válido')).toEqual({ email: 'Es obligatorio' })
  })

  it('ignores extra spaces and empty segments', () => {
    expect(parseFieldErrors('  taxId:  Es obligatorio  ;;  fullName: Es obligatorio ; ')).toEqual({
      taxId: 'Es obligatorio',
      fullName: 'Es obligatorio',
    })
  })

  it('joins a segment without a field to the previous message', () => {
    expect(parseFieldErrors('notes: Primera parte; segunda parte')).toEqual({ notes: 'Primera parte; segunda parte' })
  })

  it.each(['', null, undefined])('returns empty with %j', (detail) => {
    expect(parseFieldErrors(detail)).toEqual({})
  })
})

describe('toApiError', () => {
  it('only computes fieldErrors on 400', () => {
    const error = toApiError(415, {
      success: false,
      message: 'Tipo de contenido no soportado',
      data: 'Content-Type: Debe ser application/json',
    })
    expect(error.detail).toBe('Content-Type: Debe ser application/json')
    expect(error.fieldErrors).toEqual({})
  })

  it('an internal text without a code is never shown, in Spanish either', () => {
    const message = 'The payment must be greater than 0 and not exceed the balance'
    const error = toApiError(400, { success: false, message: 'Error de validación', data: message, errors: [{ field: null, code: null, params: {}, message }] })
    expect(getErrorMessage(error)).toBe('Los datos enviados no son válidos.')
  })

  it('detail is null if data is not a string', () => {
    expect(toApiError(400, { success: false, message: 'x', data: { a: 1 } }).detail).toBeNull()
  })

  it('a 400 from Spring gives the generic validation message', () => {
    const error = toApiError(400, { timestamp: '2026-12-15T00:00:00Z', status: 400, error: 'Bad Request', path: '/companies' })
    expect(error.message).toBe('Los datos enviados no son válidos.')
    expect(error.detail).toBeNull()
    expect(error.fieldErrors).toEqual({})
    expect(getErrorMessage(error)).toBe('Los datos enviados no son válidos.')
  })

  it('does not copy HTML from the proxy', () => {
    const error = toApiError(502, '<html><body>Bad Gateway</body></html>')
    expect(error.message).not.toContain('<')
    expect(error.detail).toBeNull()
  })
})

describe('getErrorMessage', () => {
  const conflict = toApiError(409, { success: false, message: GENERIC, data: null })

  it('uses the override if it exists', () => {
    expect(getErrorMessage(conflict, { 409: 'Ya existe un cliente con ese documento' })).toBe(
      'Ya existe un cliente con ese documento',
    )
  })

  it("uses the status's generic one without an override", () => {
    expect(getErrorMessage(conflict)).toBe('La operación entra en conflicto con el estado actual de los datos.')
    expect(getErrorMessage(conflict, { 404: 'otro' })).not.toBe(GENERIC)
  })

  it('on 429 it returns the detail', () => {
    const error = toApiError(429, {
      success: false,
      message: 'Demasiadas solicitudes',
      data: 'Debe esperar antes de volver a enviar esta invitación',
    })
    expect(getErrorMessage(error)).toBe('Debe esperar antes de volver a enviar esta invitación')
  })

  it('on 400 it removes the internal names and the repeated ones', () => {
    const error = toApiError(400, { success: false, message: 'Error de validación', data: 'a.b: Es obligatorio; ncf: Ya está registrado; c: Ya está registrado' })
    expect(getErrorMessage(error)).toBe('Ya está registrado')
  })

  it('on 400 with fields the screen does not have, it does not show a list of technical names', () => {
    const data = 'general.dateFormat: Es obligatorio; finance.openingCash: Es obligatorio'
    expect(getErrorMessage(toApiError(400, { success: false, message: 'Error de validación', data }))).toBe(MISMATCH_MESSAGE)
  })

  it('with an undefined body it gives the generic one without throwing', () => {
    expect(getErrorMessage(toApiError(503, undefined))).toBe(
      'El servicio no está disponible en este momento. Inténtalo más tarde.',
    )
  })

  it('with FETCH_ERROR it gives the connection message', () => {
    expect(getErrorMessage(toApiError('FETCH_ERROR', undefined))).toContain('conexión')
  })

  it.each([undefined, null, 'texto', new Error('boom'), { status: 500 }])('does not throw with %j', (value) => {
    expect(getErrorMessage(value)).toBe('Ocurrió un error inesperado. Inténtalo de nuevo.')
  })
})

describe('isUncertainWrite', () => {
  it('is true with 504 and TIMEOUT_ERROR', () => {
    expect(isUncertainWrite(toApiError(504, undefined))).toBe(true)
    expect(isUncertainWrite(toApiError('TIMEOUT_ERROR', undefined))).toBe(true)
  })

  it('is false with 500 and with values that are not an ApiError', () => {
    expect(isUncertainWrite(toApiError(500, undefined))).toBe(false)
    expect(isUncertainWrite(new Error('x'))).toBe(false)
  })
})
