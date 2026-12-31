import { translator } from '@/shared/i18n'
import { addDays, formatBusinessDate, todayIso } from '@/shared/lib/businessDate'
import type { StockLot } from '../api/inventoryApi'

const t = translator('inventory')

/** Lots and their expiry dates: texts and rules shared by the screens. */

/** Limit of `LotQuantity`. */
export const LOT_MAX = 60
/** From how many days before its date a lot is marked, if the company does not get warnings. */
const EXPIRES_SOON_DAYS = 30
export const soonDays = (alertDays: readonly number[]) => (alertDays.length > 0 ? Math.max(...alertDays) : EXPIRES_SOON_DAYS)

/** What entered before the product was controlled by lot has none. */
export const lotName = (lot: string | null) => lot ?? t('withoutLot')

export const lotWithDate = ({ lot, expiresOn }: Pick<StockLot, 'lot' | 'expiresOn'>) =>
  (expiresOn ? t('lotUntil', { lot: lotName(lot), date: formatBusinessDate(expiresOn) }) : lotName(lot))

/** On its last day it can still be sold. */
export function expiryStatus(expiresOn: string | null, soon: number, today = todayIso()): { tone: 'danger' | 'warning' | 'success' | 'neutral'; label: string } {
  if (expiresOn === null) return { tone: 'neutral', label: t('doesNotExpire') }
  if (expiresOn < today) return { tone: 'danger', label: t('expired') }
  if (expiresOn === today) return { tone: 'warning', label: t('expiresToday') }
  if (expiresOn > addDays(today, soon)) return { tone: 'success', label: t('notExpired') }
  return { tone: 'warning', label: t('expiresInDays', { count: Math.round((Date.parse(expiresOn) - Date.parse(today)) / 86_400_000) }) }
}

/** Options of the list's filter → last date it asks for. */
export const EXPIRY_FILTERS = ['expired', '7', '15', '30', '90'] as const
export type ExpiryFilter = (typeof EXPIRY_FILTERS)[number]
export const expiresUntil = (filter: ExpiryFilter, today = todayIso()) => addDays(today, filter === 'expired' ? -1 : Number(filter))
export const expiryFilterLabel = (filter: ExpiryFilter) => (filter === 'expired' ? t('onlyExpired') : t('expiresWithin', { days: filter }))
