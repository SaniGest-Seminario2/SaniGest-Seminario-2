import { z } from 'zod'
import { translator } from '@/shared/i18n'

const t = translator('common')

/**
 * Field schemas shared among forms (customers, suppliers…), with the same texts as the backend.
 * They all accept the empty field: each form decides whether it is required.
 */
/** Rule of `CustomerPolicy` and `SupplierPolicy`: whoever buys or sells on credit must be reachable. */
export const CREDIT_CONTACT_REQUIRED = t('creditContactRequired')
export const CREDIT_CONTACT_HINT = t('creditContactHint')
export const REQUIRED = t('required')
export const maxLengthMessage = (count: number) => t('maxLength', { max: count })

/** Tax document: same texts in company, customers and suppliers. */
export const RNC_MESSAGE = t('invalidRnc')
export const TAX_ID_MESSAGE = t('invalidTaxId')

/**
 * Ported from `DominicanPhone.java`: local with 10 digits (809, 829 or 849) or, with `+`, international. A
 * foreign number without `+` is rejected because it is almost always a typing error.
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
export const optionalPhone = z.string().trim().refine((value) => value === '' || PHONE_PATTERN.test(value), PHONE_MESSAGE)
export const optionalEmail = z.string().trim().max(EMAIL_MAX, maxLengthMessage(EMAIL_MAX))
  .refine((value) => value === '' || z.email().safeParse(value).success, EMAIL_MESSAGE)
