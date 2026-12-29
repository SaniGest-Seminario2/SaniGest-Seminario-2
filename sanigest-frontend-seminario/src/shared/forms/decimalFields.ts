import { z } from 'zod'
import { toCents } from '@/shared/lib/decimal'
import { NORMALIZED_MONEY, normalizeMoney } from '@/shared/lib/money'
import { normalizeQuantity, quantityScale } from '@/shared/lib/quantity'
import { translator } from '@/shared/i18n'

const t = translator('common')

/**
 * Campos numéricos de los documentos comerciales, con los límites de los contratos (compras, facturas): números como
 * string decimal; cantidad > 0 con los decimales de la configuración (máx. 4); dinero ≥ 0 con 2; porcentajes 0–100
 * con hasta 2.
 */

export const MONEY_MESSAGE = t('invalidMoney')
export const PERCENT_MESSAGE = t('invalidPercent')
export const QUANTITY_MESSAGE = t('invalidQuantity')
export const DATE_MESSAGE = t('invalidDate')
/** Mismos textos que el 400 del servidor. */
export const AMOUNT_POSITIVE = t('amountPositive')
export const DATE_IN_FUTURE = t('dateInFuture')
export const decimalsMessage = (n: number) =>
  n === 0 ? t('wholeNumber') : t('maxDecimals', { count: n })

const PERCENT = /^\d{1,3}(?:\.\d{1,2})?$/

export const isPercent = (value: string) => PERCENT.test(value) && toCents(value) <= 10_000n

export const moneyField = () => z.string().refine((v) => NORMALIZED_MONEY.test(v), MONEY_MESSAGE)
export const percentField = () => z.string().trim().refine(isPercent, PERCENT_MESSAGE)
export const quantityField = (decimals: number) => z.string().trim().superRefine((value, ctx) => {
  const normalized = normalizeQuantity(value)
  if (normalized === null || /^0(?:\.0*)?$/.test(normalized)) ctx.addIssue({ code: 'custom', message: QUANTITY_MESSAGE })
  else if (quantityScale(normalized) > decimals) ctx.addIssue({ code: 'custom', message: decimalsMessage(decimals) })
})

/** `"10"` → `"10.00"`: porcentajes y tasas viajan con 2 decimales. */
export const percentText = (value: string) => normalizeMoney(value) ?? value
export const quantityText = (value: string) => normalizeQuantity(value) ?? value
