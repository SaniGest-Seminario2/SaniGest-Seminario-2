import { describe, expect, it } from 'vitest'
import {
  type ApiError,
  getErrorMessage,
  isApiResponse,
  isUncertainWrite,
  MISMATCH_MESSAGE,
  parseFieldErrors,
  toApiError,
  unwrapApiResponse,
} from '@/shared/api'

const GENERIC = 'No se pudo procesar la solicitud'

function errorOf(result: ReturnType<typeof unwrapApiResponse>): ApiError {
  if (!('error' in result)) throw new Error('se esperaba un error')
  return result.error
}

describe('isApiResponse', () => {
  it('exige success booleano y message string', () => {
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
  it.each([200, 201, 202])('devuelve data con %i', (status) => {
    expect(unwrapApiResponse(status, { success: true, message: 'ok', data: { id: 1 } })).toEqual({ data: { id: 1 } })
  })

  it('devuelve data: null', () => {
    expect(unwrapApiResponse(200, { success: true, message: 'ok', data: null })).toEqual({ data: null })
  })

  it('un 200 con success: false es error', () => {
    const error = errorOf(unwrapApiResponse(200, { success: false, message: 'Falló', data: null }))
    expect(error.status).toBe(200)
    expect(error.message).toBe('Falló')
  })

  it('un 2xx sin formato ApiResponse es PARSE_ERROR', () => {
    expect(errorOf(unwrapApiResponse(200, '<html></html>')).status).toBe('PARSE_ERROR')
  })

  it('un 400 de validación trae fieldErrors', () => {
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
  it('separa solo por el primer ": "', () => {
    expect(parseFieldErrors('role: Valor no permitido. Valores: A, B')).toEqual({ role: 'Valor no permitido. Valores: A, B' })
  })

  it('acepta campos anidados', () => {
    expect(parseFieldErrors('body: El cuerpo es inválido; items[0].price: Debe ser positivo')).toEqual({
      body: 'El cuerpo es inválido',
      'items[0].price': 'Debe ser positivo',
    })
  })

  it('conserva el primer mensaje de un campo repetido', () => {
    expect(parseFieldErrors('email: Es obligatorio; email: Debe ser válido')).toEqual({ email: 'Es obligatorio' })
  })

  it('ignora espacios extra y segmentos vacíos', () => {
    expect(parseFieldErrors('  taxId:  Es obligatorio  ;;  fullName: Es obligatorio ; ')).toEqual({
      taxId: 'Es obligatorio',
      fullName: 'Es obligatorio',
    })
  })

  it('une al mensaje anterior un segmento sin campo', () => {
    expect(parseFieldErrors('notes: Primera parte; segunda parte')).toEqual({ notes: 'Primera parte; segunda parte' })
  })

  it.each(['', null, undefined])('devuelve vacío con %j', (detail) => {
    expect(parseFieldErrors(detail)).toEqual({})
  })
})

describe('toApiError', () => {
  it('solo calcula fieldErrors en 400', () => {
    const error = toApiError(415, {
      success: false,
      message: 'Tipo de contenido no soportado',
      data: 'Content-Type: Debe ser application/json',
    })
    expect(error.detail).toBe('Content-Type: Debe ser application/json')
    expect(error.fieldErrors).toEqual({})
  })

  it('detail es null si data no es string', () => {
    expect(toApiError(400, { success: false, message: 'x', data: { a: 1 } }).detail).toBeNull()
  })

  it('un 400 de Spring da el mensaje genérico de validación', () => {
    const error = toApiError(400, { timestamp: '2026-12-15T00:00:00Z', status: 400, error: 'Bad Request', path: '/companies' })
    expect(error.message).toBe('Los datos enviados no son válidos.')
    expect(error.detail).toBeNull()
    expect(error.fieldErrors).toEqual({})
    expect(getErrorMessage(error)).toBe('Los datos enviados no son válidos.')
  })

  it('no copia HTML del proxy', () => {
    const error = toApiError(502, '<html><body>Bad Gateway</body></html>')
    expect(error.message).not.toContain('<')
    expect(error.detail).toBeNull()
  })
})

describe('getErrorMessage', () => {
  const conflict = toApiError(409, { success: false, message: GENERIC, data: null })

  it('usa el override si existe', () => {
    expect(getErrorMessage(conflict, { 409: 'Ya existe un cliente con ese documento' })).toBe(
      'Ya existe un cliente con ese documento',
    )
  })

  it('usa el genérico del status sin override', () => {
    expect(getErrorMessage(conflict)).toBe('La operación entra en conflicto con el estado actual de los datos.')
    expect(getErrorMessage(conflict, { 404: 'otro' })).not.toBe(GENERIC)
  })

  it('en 429 devuelve el detail', () => {
    const error = toApiError(429, {
      success: false,
      message: 'Demasiadas solicitudes',
      data: 'Debe esperar antes de volver a enviar esta invitación',
    })
    expect(getErrorMessage(error)).toBe('Debe esperar antes de volver a enviar esta invitación')
  })

  it('en 400 quita los nombres internos y los repetidos', () => {
    const error = toApiError(400, { success: false, message: 'Error de validación', data: 'a.b: Es obligatorio; ncf: Ya está registrado; c: Ya está registrado' })
    expect(getErrorMessage(error)).toBe('Ya está registrado')
  })

  it('en 400 con campos que la pantalla no tiene, no muestra una lista de nombres técnicos', () => {
    const data = 'general.dateFormat: Es obligatorio; finance.openingCash: Es obligatorio'
    expect(getErrorMessage(toApiError(400, { success: false, message: 'Error de validación', data }))).toBe(MISMATCH_MESSAGE)
  })

  it('con cuerpo undefined da el genérico sin lanzar', () => {
    expect(getErrorMessage(toApiError(503, undefined))).toBe(
      'El servicio no está disponible en este momento. Inténtalo más tarde.',
    )
  })

  it('con FETCH_ERROR da el mensaje de conexión', () => {
    expect(getErrorMessage(toApiError('FETCH_ERROR', undefined))).toContain('conexión')
  })

  it.each([undefined, null, 'texto', new Error('boom'), { status: 500 }])('no lanza con %j', (value) => {
    expect(getErrorMessage(value)).toBe('Ocurrió un error inesperado. Inténtalo de nuevo.')
  })
})

describe('isUncertainWrite', () => {
  it('es true con 504 y TIMEOUT_ERROR', () => {
    expect(isUncertainWrite(toApiError(504, undefined))).toBe(true)
    expect(isUncertainWrite(toApiError('TIMEOUT_ERROR', undefined))).toBe(true)
  })

  it('es false con 500 y con valores que no son ApiError', () => {
    expect(isUncertainWrite(toApiError(500, undefined))).toBe(false)
    expect(isUncertainWrite(new Error('x'))).toBe(false)
  })
})
