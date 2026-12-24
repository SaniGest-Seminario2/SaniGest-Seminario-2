import { z } from 'zod'

/**
 * Esquemas de campo compartidos entre formularios (clientes, proveedores…), con los mismos textos que el backend.
 * Todos aceptan el campo vacío: la obligatoriedad la decide cada formulario.
 */
/** Regla de `CustomerPolicy` y `SupplierPolicy`: a quien compra o vende a crédito hay que poder contactarlo. */
export const CREDIT_CONTACT_REQUIRED = 'Con crédito, indica un teléfono o un correo'
export const CREDIT_CONTACT_HINT = 'Con crédito es obligatorio un teléfono o un correo.'
export const REQUIRED = 'Es obligatorio'
export const maxLengthMessage = (n: number) => `Debe tener como máximo ${n} caracteres`

/** Documento fiscal: mismos textos en empresa, clientes y proveedores. */
export const RNC_MESSAGE = 'Debe ser un RNC válido (9 dígitos)'
export const TAX_ID_MESSAGE = 'Debe ser una cédula (11 dígitos) o un RNC (9 dígitos) válido'

/**
 * Portado de `DominicanPhone.java`: local de 10 dígitos (809, 829 u 849) o, con `+`, internacional. Un número
 * extranjero sin `+` se rechaza porque casi siempre es un error de tecleo.
 */
export const PHONE_PATTERN = new RegExp(
  '^(?:(?:1[ -]?)?(?:\\(8[024]9\\)|8[024]9)[ -]?[0-9]{3}[ -]?[0-9]{4}'
  + '|\\+1[ -]?(?:\\([2-9][0-9]{2}\\)|[2-9][0-9]{2})[ -]?[0-9]{3}[ -]?[0-9]{4}'
  + '|(?=.{8,20}$)\\+[2-9](?:[ ()-]*[0-9]){6,14})$',
)
export const PHONE_MESSAGE = 'Debe ser un teléfono válido (10 dígitos con 809, 829 u 849, o internacional con + y código de país)'
export const EMAIL_MAX = 254
export const EMAIL_MESSAGE = 'Debe ser un correo electrónico válido'

export const optionalText = (limit: number) => z.string().trim().max(limit, maxLengthMessage(limit))
export const optionalPhone = z.string().trim().refine((v) => v === '' || PHONE_PATTERN.test(v), PHONE_MESSAGE)
export const optionalEmail = z.string().trim().max(EMAIL_MAX, maxLengthMessage(EMAIL_MAX))
  .refine((v) => v === '' || z.email().safeParse(v).success, EMAIL_MESSAGE)
