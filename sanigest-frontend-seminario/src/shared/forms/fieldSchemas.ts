import { z } from 'zod'
import { translator } from '@/shared/i18n'

const t = translator('common')

/**
 * Esquemas de campo compartidos entre formularios (clientes, proveedores…), con los mismos textos que el backend.
 * Todos aceptan el campo vacío: la obligatoriedad la decide cada formulario.
 */
/** Regla de `CustomerPolicy` y `SupplierPolicy`: a quien compra o vende a crédito hay que poder contactarlo. */
export const CREDIT_CONTACT_REQUIRED = t('creditContactRequired')
export const CREDIT_CONTACT_HINT = t('creditContactHint')
export const REQUIRED = t('required')
export const maxLengthMessage = (n: number) => t('maxLength', { max: n })

/** Documento fiscal: mismos textos en empresa, clientes y proveedores. */
export const RNC_MESSAGE = t('invalidRnc')
export const TAX_ID_MESSAGE = t('invalidTaxId')

/**
 * Portado de `DominicanPhone.java`: local de 10 dígitos (809, 829 u 849) o, con `+`, internacional. Un número
 * extranjero sin `+` se rechaza porque casi siempre es un error de tecleo.
 */
export const PHONE_PATTERN = new RegExp(
  '^(?:(?:1[ -]?)?(?:\\(8[024]9\\)|8[024]9)[ -]?[0-9]{3}[ -]?[0-9]{4}'
  + '|\\+1[ -]?(?:\\([2-9][0-9]{2}\\)|[2-9][0-9]{2})[ -]?[0-9]{3}[ -]?[0-9]{4}'
  + '|(?=.{8,20}$)\\+[2-9](?:[ ()-]*[0-9]){6,14})$',
)
export const PHONE_MESSAGE = t('invalidPhone')
export const EMAIL_MAX = 254
export const EMAIL_MESSAGE = t('invalidEmail')

export const optionalText = (limit: number) => z.string().trim().max(limit, maxLengthMessage(limit))
export const optionalPhone = z.string().trim().refine((v) => v === '' || PHONE_PATTERN.test(v), PHONE_MESSAGE)
export const optionalEmail = z.string().trim().max(EMAIL_MAX, maxLengthMessage(EMAIL_MAX))
  .refine((v) => v === '' || z.email().safeParse(v).success, EMAIL_MESSAGE)
