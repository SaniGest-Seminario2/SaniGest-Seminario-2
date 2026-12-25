import { csvAmount, csvContent, escapeCsv, tooManyRowsMessage } from '@/shared/lib/csv'
import { methodLabel } from './format'
import { ORIGIN_LABELS, TYPE_LABELS, type MovementRow } from './types'

/** "Exportar CSV" de la maqueta: sus columnas, con el formato y el límite comunes (`shared/lib/csv.ts`). */

export const CSV_FILE = 'movimientos.csv'
export const CSV_HEADERS = ['Referencia', 'Fecha', 'Concepto', 'Categoría', 'Tipo', 'Origen', 'Medio', 'Importe'] as const

export const tooManyRows = (total: number) => tooManyRowsMessage(total, 'movimientos')

/** El importe va sin signo, como en la maqueta: lo da la columna Tipo. */
export const movementsCsv = (rows: readonly MovementRow[]): string => csvContent(CSV_HEADERS, rows.map((m) => [
  escapeCsv(m.number), escapeCsv(m.date), escapeCsv(m.concept), escapeCsv(m.category), escapeCsv(TYPE_LABELS[m.type]),
  escapeCsv(ORIGIN_LABELS[m.origin]), escapeCsv(methodLabel(m)), csvAmount(m.amount),
]))
