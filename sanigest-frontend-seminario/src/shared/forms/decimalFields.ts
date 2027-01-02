import { z } from 'zod'
import { toCents } from '@/shared/lib/decimal'
import { NORMALIZED_MONEY, normalizeMoney } from '@/shared/lib/money'
import { normalizeQuantity, quantityScale } from '@/shared/lib/quantity'
import { translator } from '@/shared/i18n'

const t = translator('common')

/**
 * Numeric fields of the business documents, with the limits of the contracts (purchases, invoices): numbers as a
 * decimal string; quantity > 0 with the decimals of the settings (max. 4); money ≥ 0 with 2; percentages 0–100 with
 * up to 2.
 */

export const MONEY_MESSAGE = t('invalidMoney')
export const PERCENT_MESSAGE = t('invalidPercent')
export const QUANTITY_MESSAGE = t('invalidQuantity')
export const DATE_MESSAGE = t('invalidDate')
/** Same texts as the server's 400. */
export const AMOUNT_POSITIVE = t('amountPositive')
export const DATE_IN_FUTURE = t('dateInFuture')
export const decimalsMessage = (count: number) =>
  count === 0 ? t('wholeNumber') : t('maxDecimals', { count })

const PERCENT = /^\d{1,3}(?:\.\d{1,2})?$/

export const isPercent = (value: string) => PERCENT.test(value) && toCents(value) <= 10_000n

export const moneyField = () => z.string().refine((value) => NORMALIZED_MONEY.test(value), MONEY_MESSAGE)
export const percentField = () => z.string().trim().refine(isPercent, PERCENT_MESSAGE)
export const quantityField = (decimals: number) => z.string().trim().superRefine((value, context) => {
  const normalized = normalizeQuantity(value)
  if (normalized === null || /^0(?:\.0*)?$/.test(normalized)) context.addIssue({ code: 'custom', message: QUANTITY_MESSAGE })
  else if (quantityScale(normalized) > decimals) context.addIssue({ code: 'custom', message: decimalsMessage(decimals) })
})

/** `"10"` → `"10.00"`: percentages and rates travel with 2 decimals. */
export const percentText = (value: string) => normalizeMoney(value) ?? value
export const quantityText = (value: string) => normalizeQuantity(value) ?? value
