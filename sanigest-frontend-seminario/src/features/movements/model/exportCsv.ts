import { language, spanishTranslator, translator } from '@/shared/i18n'
import { BOM } from '@/shared/lib/csv'
import { categoryLabel, conceptLabel } from './serverTexts'

const t = translator('movements')
const spanish = spanishTranslator('movements')

const LABELS = [
  'type_INCOME', 'type_EXPENSE', 'type_INTERNAL_TRANSFER',
  'origin_COLLECTION', 'origin_CASH_SALE', 'origin_SUPPLIER_PAYMENT', 'origin_CASH_PURCHASE', 'origin_CREDIT_NOTE_REFUND',
  'origin_SUPPLIER_NOTE', 'origin_MANUAL', 'method_CASH', 'method_TRANSFER', 'method_CARD', 'method_CHECK',
  'noMethod', 'noAccount', 'voided', 'csvActive',
] as const
/** Texto del servidor → texto en el idioma del usuario. */
const TEXTS: ReadonlyMap<string, string> = new Map(LABELS.map((key) => [spanish(key), t(key)]))

/** Posiciones en `csvHeaders`. */
const CONCEPT = 2
const CATEGORY = 3
const TYPE = 4
const ORIGIN = 5
const METHOD = 6
const ACCOUNT = 8
const STATUS = 10
/** Columnas con textos del servidor. Las demás son datos: un destino llamado «Efectivo» no se traduce. */
const FIXED: ReadonlySet<number> = new Set([TYPE, ORIGIN, METHOD, STATUS])

/** Cada campo va entre comillas, y puede llevar dentro `;`, saltos de línea y comillas duplicadas. */
const FIELD = /"((?:[^"]|"")*)"(;|\r\n|$)/g

/** El CSV de ingresos y egresos que arma el servidor, siempre en español, con los mismos textos que la pantalla. */
export function translateMovementsCsv(content: string): string {
  const rows: { value: string; end: string }[][] = [[]]
  for (const [, value, end] of content.matchAll(FIELD)) {
    rows.at(-1)?.push({ value, end })
    if (end === '\r\n') rows.push([])
  }
  // Si el servidor cambia las columnas, se descarga como llegó: mejor en español que con un dato cambiado.
  if (rows[0].map((f) => f.value).join('|') !== spanish('csvHeaders')) return content
  const headers = t('csvHeaders').split('|')
  return BOM + rows.map((row, line) => row.map(({ value, end }, i) => {
    const text = line === 0 ? headers[i] : cell(value, i, row[ORIGIN]?.value)
    return `"${text}"${end}`
  }).join('')).join('')
}

function cell(value: string, column: number, origin: string | undefined): string {
  if (column === CATEGORY) return categoryLabel(value)
  // El de uno manual lo escribió alguien.
  if (column === CONCEPT) return origin === spanish('origin_MANUAL') ? value : conceptLabel({ origin: 'COLLECTION', concept: value })
  if (FIXED.has(column) || (column === ACCOUNT && value === spanish('noAccount'))) return TEXTS.get(value) ?? value
  return value
}

/** El archivo para guardar. En español es el del servidor, byte por byte. */
export async function localizedCsv(file: Blob): Promise<Blob> {
  return language === 'es' ? file : new Blob([translateMovementsCsv(await file.text())], { type: file.type })
}
