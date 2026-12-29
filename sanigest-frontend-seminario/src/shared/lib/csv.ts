/**
 * Exportación CSV de lo filtrado, como `movimientos.js` de la maqueta: separador `;`, BOM UTF-8 (Excel reconoce los
 * acentos), cada campo entre comillas con las comillas duplicadas y las fórmulas neutralizadas. Importes como
 * decimales sin formato de moneda y fechas ISO, para que la hoja los lea como números y fechas.
 */

import { locale, translator } from '@/shared/i18n'
import { downloadFile } from './download'

const common = translator('common')

export const CSV_MAX_ROWS = 5000
export const CSV_PAGE_SIZE = 100
export const BOM = '\uFEFF'

const count = new Intl.NumberFormat(locale)

/** `noun` en plural: "ventas", "movimientos". */
export const tooManyRowsMessage = (total: number, noun: string) =>
  common('tooManyRows', { total: count.format(total), noun, max: count.format(CSV_MAX_ROWS) })

/**
 * Un campo entre comillas. Si empieza por `=`, `+`, `-` o `@` (Excel lo ejecutaría como fórmula: inyección CSV), se
 * antepone `'`. Se aplica a todo texto, incluso al que viene del servidor (nombres de clientes).
 */
export function escapeCsv(value: string | number | null | undefined): string {
  const text = String(value ?? '').replace(/^[=+\-@]/, "'$&")
  return `"${text.replaceAll('"', '""')}"`
}

/** Los importes no son texto libre: van sin neutralizar. */
export const csvAmount = (value: string) => `"${value}"`

/** Encabezados y filas de campos **ya escapados** (`escapeCsv`, `csvAmount`) → el archivo, con BOM y CRLF. */
export function csvContent(headers: readonly string[], rows: readonly (readonly string[])[]): string {
  return BOM + [headers.map(escapeCsv), ...rows].map((fields) => fields.join(';')).join('\r\n')
}

export type CollectResult<T> = { ok: true; rows: T[] } | { ok: false; total: number }

/**
 * Recorre las páginas (`size=100`) del filtro actual. Si el filtro supera `CSV_MAX_ROWS`, se detiene tras la primera
 * página sin descargar el resto.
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
