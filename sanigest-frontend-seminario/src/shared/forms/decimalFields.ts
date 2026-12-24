import { z } from 'zod'
import { toCents } from '@/shared/lib/decimal'
import { NORMALIZED_MONEY, normalizeMoney } from '@/shared/lib/money'
import { normalizeQuantity, quantityScale } from '@/shared/lib/quantity'

/**
 * Campos numéricos de los documentos comerciales, con los límites de los contratos (compras, facturas): números como
 * string decimal; cantidad > 0 con los decimales de la configuración (máx. 4); dinero ≥ 0 con 2; porcentajes 0–100
 * con hasta 2.
 */

export const MONEY_MESSAGE = 'Debe ser un monto válido, mayor o igual que 0, con 2 decimales'
export const PERCENT_MESSAGE = 'Debe estar entre 0 y 100, con hasta 2 decimales'
export const QUANTITY_MESSAGE = 'Debe ser una cantidad mayor que 0'
export const DATE_MESSAGE = 'Debe ser una fecha válida'
/** Mismos textos que el 400 del servidor. */
export const AMOUNT_POSITIVE = 'Debe ser mayor que 0'
export const DATE_IN_FUTURE = 'No puede ser posterior a hoy'
export const decimalsMessage = (n: number) =>
  n === 0 ? 'Debe ser un número entero' : `Debe tener como máximo ${n} ${n === 1 ? 'decimal' : 'decimales'}`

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
