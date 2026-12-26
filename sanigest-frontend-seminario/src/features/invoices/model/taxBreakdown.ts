import { trimPercent } from '@/shared/lib/businessDate'
import { fromCents, toCents } from '@/shared/lib/decimal'
import type { InvoiceLine } from './types'

export type TaxedLine = Pick<InvoiceLine, 'itbisRate' | 'itbisExempt' | 'subtotal' | 'discount'>

export const itbisLabel = (l: Pick<InvoiceLine, 'itbisRate' | 'itbisExempt'>) => (l.itbisExempt ? 'Exento' : `${trimPercent(l.itbisRate)}%`)

/** Importe sin ITBIS de cada tasa y de lo exento: de mayor a menor tasa, y lo exento al final. */
export function taxBreakdown(lines: readonly TaxedLine[]): { label: string; amount: string }[] {
  const groups = new Map<string, { order: bigint; cents: bigint }>()
  for (const line of lines) {
    const label = line.itbisExempt ? 'Exento' : `Gravado ${itbisLabel(line)}`
    const cents = toCents(line.subtotal) - toCents(line.discount) + (groups.get(label)?.cents ?? 0n)
    groups.set(label, { order: line.itbisExempt ? -1n : toCents(line.itbisRate), cents })
  }
  return [...groups].sort(([, a], [, b]) => Number(b.order - a.order)).map(([label, { cents }]) => ({ label, amount: fromCents(cents) }))
}
