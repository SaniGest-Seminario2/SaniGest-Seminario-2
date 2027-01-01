import { trimPercent } from '@/shared/lib/businessDate'
import { fromCents, toCents } from '@/shared/lib/decimal'
import { translator, type DocumentTranslator } from '@/shared/i18n'
import type { InvoiceLine } from '@/types/invoices'

const onScreen = translator('documents')

export type TaxedLine = Pick<InvoiceLine, 'itbisRate' | 'itbisExempt' | 'subtotal' | 'discount'>

export const itbisLabel = (line: Pick<InvoiceLine, 'itbisRate' | 'itbisExempt'>, doc: DocumentTranslator = onScreen) => (line.itbisExempt ? doc('exempt') : `${trimPercent(line.itbisRate)}%`)

/** Amount without ITBIS of each rate and of what is exempt: from highest to lowest rate, and the exempt part at the end. */
export function taxBreakdown(lines: readonly TaxedLine[], doc: DocumentTranslator = onScreen): { label: string; amount: string }[] {
  const groups = new Map<string, { order: bigint; cents: bigint }>()
  for (const line of lines) {
    const label = line.itbisExempt ? doc('exempt') : doc('taxed', { rate: itbisLabel(line, doc) })
    const cents = toCents(line.subtotal) - toCents(line.discount) + (groups.get(label)?.cents ?? 0n)
    groups.set(label, { order: line.itbisExempt ? -1n : toCents(line.itbisRate), cents })
  }
  return [...groups].sort(([, left], [, right]) => Number(right.order - left.order)).map(([label, { cents }]) => ({ label, amount: fromCents(cents) }))
}
