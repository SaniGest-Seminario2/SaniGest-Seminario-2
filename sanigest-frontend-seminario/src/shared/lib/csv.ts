/**
 * CSV export of what is filtered, like the mockup's `movimientos.js`: `;` separator, UTF-8 BOM (Excel recognizes
 * the accents), each field in quotes with the quotes doubled and the formulas neutralized. Amounts as decimals
 * without currency format and ISO dates, so that the spreadsheet reads them as numbers and dates.
 */

import { locale, translator } from '@/shared/i18n'
import { downloadFile } from './download'

const common = translator('common')

export const CSV_MAX_ROWS = 5000
export const CSV_PAGE_SIZE = 100
export const BOM = '\uFEFF'

const count = new Intl.NumberFormat(locale)

/** `noun` in plural: "ventas", "movimientos". */
export const tooManyRowsMessage = (total: number, noun: string) =>
  common('tooManyRows', { total: count.format(total), noun, max: count.format(CSV_MAX_ROWS) })

/**
 * A field in quotes. If it starts with `=`, `+`, `-` or `@` (Excel would run it as a formula: CSV injection), `'`
 * is put in front. It applies to all text, even the one that comes from the server (customer names).
 */
export function escapeCsv(value: string | number | null | undefined): string {
  const text = String(value ?? '').replace(/^[=+\-@]/, "'$&")
  return `"${text.replaceAll('"', '""')}"`
}

/** The amounts are not free text: they go without being neutralized. */
export const csvAmount = (value: string) => `"${value}"`

/** Headers and rows of **already escaped** fields (`escapeCsv`, `csvAmount`) → the file, with BOM and CRLF. */
export function csvContent(headers: readonly string[], rows: readonly (readonly string[])[]): string {
  return BOM + [headers.map(escapeCsv), ...rows].map((fields) => fields.join(';')).join('\r\n')
}

export type CollectResult<T> = { ok: true; rows: T[] } | { ok: false; total: number }

/**
 * Goes through the pages (`size=100`) of the current filter. If the filter exceeds `CSV_MAX_ROWS`, it stops after
 * the first page without downloading the rest.
 */
export async function collectPages<T>(
  fetchPage: (page: number) => Promise<{ items: T[]; totalElements: number; totalPages: number }>,
): Promise<CollectResult<T>> {
  const first = await fetchPage(0)
  if (first.totalElements > CSV_MAX_ROWS) return { ok: false, total: first.totalElements }
  const rows = [...first.items]
  for (let page = 1; page < first.totalPages; page += 1) rows.push(...(await fetchPage(page)).items)
  return { ok: true, rows }
}

export const downloadCsv = (filename: string, content: string): void =>
  downloadFile(filename, new Blob([content], { type: 'text/csv;charset=utf-8' }))
