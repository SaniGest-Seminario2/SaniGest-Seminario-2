import { z } from 'zod'

/**
 * Esquemas de campo compartidos entre formularios (clientes, proveedores…), con los mismos textos que el backend.
 * Todos aceptan el campo vacío: la obligatoriedad la decide cada formulario.
 */
export const REQUIRED = 'Es obligatorio'
export const maxLengthMessage = (n: number) => `Debe tener como máximo ${n} caracteres`

export const PHONE_PATTERN = /^\+?\(?[0-9][0-9 ()-]{6,18}$/
export const PHONE_MESSAGE = 'Debe ser un teléfono válido (7 a 20 dígitos, +, espacios, guiones o paréntesis)'
export const EMAIL_MAX = 254
export const EMAIL_MESSAGE = 'Debe ser un correo electrónico válido'

export const optionalText = (limit: number) => z.string().trim().max(limit, maxLengthMessage(limit))
export const optionalPhone = z.string().trim().refine((v) => v === '' || PHONE_PATTERN.test(v), PHONE_MESSAGE)
export const optionalEmail = z.string().trim().max(EMAIL_MAX, maxLengthMessage(EMAIL_MAX))
  .refine((v) => v === '' || z.email().safeParse(v).success, EMAIL_MESSAGE)
