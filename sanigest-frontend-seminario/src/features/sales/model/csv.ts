import type { Sale, SalesPage } from './types'
import { PAYMENT_CONDITION_LABELS, PAYMENT_STATUS_LABELS } from './types'

/**
 * Exportación CSV de lo filtrado, como `movimientos.js` de la maqueta: separador `;`, BOM UTF-8 (Excel reconoce los
 * acentos), cada campo entre comillas con las comillas duplicadas y las fórmulas neutralizadas. Importes como
 * decimales sin formato de moneda y fechas ISO, para que la hoja los lea como números y fechas.
 */

export const CSV_MAX_ROWS = 5000
export const CSV_PAGE_SIZE = 100
export const BOM = '\uFEFF'
export const tooManyRows = (total: number) =>
  `Hay ${new Intl.NumberFormat('es-DO').format(total)} ventas y el máximo para exportar es ${new Intl.NumberFormat('es-DO').format(CSV_MAX_ROWS)}. Acota el período.`

export const CSV_HEADERS = [
  'Factura', 'NCF', 'Cliente', 'Fecha', 'Condición', 'Total', 'Cobrado', 'Saldo', 'Estado de pago',
] as const

/**
 * Un campo entre comillas. Si empieza por `=`, `+`, `-` o `@` (Excel lo ejecutaría como fórmula: inyección CSV), se
 * antepone `'`. Se aplica a todo texto, incluso al que viene del servidor (nombres de clientes).
 */
export function escapeCsv(value: string | number | null | undefined): string {
  const text = String(value ?? '').replace(/^[=+\-@]/, "'$&")
  return `"${text.replaceAll('"', '""')}"`
}

/** Los importes no son texto libre: van sin neutralizar (no hay negativos en una venta, pero no se alteran). */
const amount = (value: string) => `"${value}"`

export function salesCsv(rows: readonly Sale[]): string {
  const lines = [
    CSV_HEADERS.map(escapeCsv).join(';'),
    ...rows.map((s) => [
      escapeCsv(s.number), escapeCsv(s.ncf), escapeCsv(s.customerName), escapeCsv(s.issueDate),
      escapeCsv(PAYMENT_CONDITION_LABELS[s.paymentCondition]), amount(s.total), amount(s.collected), amount(s.balance),
      escapeCsv(PAYMENT_STATUS_LABELS[s.paymentStatus]),
    ].join(';')),
  ]
  return BOM + lines.join('\r\n')
}

export type CollectResult = { ok: true; rows: Sale[] } | { ok: false; total: number }

/**
 * Recorre las páginas (`size=100`) del filtro actual. Si el filtro supera `CSV_MAX_ROWS`, se detiene tras la primera
 * página sin descargar el resto. Exportar en el servidor queda como ticket (ver ../api/contract.md).
 */
export async function collectSales(fetchPage: (page: number) => Promise<SalesPage>): Promise<CollectResult> {
  const first = await fetchPage(0)
  if (first.totalElements > CSV_MAX_ROWS) return { ok: false, total: first.totalElements }
  const rows = [...first.items]
  for (let page = 1; page < first.totalPages; page += 1) rows.push(...(await fetchPage(page)).items)
  return { ok: true, rows }
}

export function downloadCsv(filename: string, content: string): void {
  const url = URL.createObjectURL(new Blob([content], { type: 'text/csv;charset=utf-8' }))
  const link = document.createElement('a')
  link.href = url
  link.download = filename
  link.click()
  setTimeout(() => URL.revokeObjectURL(url), 1000)
}
