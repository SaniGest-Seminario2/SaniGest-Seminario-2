import { isApiError } from '@/shared/api'
import { translator } from '@/shared/i18n'
import { readXlsx } from '@/shared/lib/xlsx/readXlsx'
import { XlsxError } from '@/shared/lib/xlsx/zip'
import { readContent, type ImportColumn, type RawRow } from './columns'

const t = translator('imports')

/** Respuesta de `POST /{recurso}/import`. `existingRows`: posición en el lote de las omitidas porque ya existían. */
export type ImportResult = { newCount: number; existingRows: number[] }
/** Envía un lote; lanza `ApiError`. Con `validateOnly` solo comprueba. */
export type SendRows<T> = (rows: T[], validateOnly: boolean) => Promise<ImportResult>

export type ImportSpec<F extends string, T> = {
  columns: readonly ImportColumn<F>[]
  /** Valores del archivo → cuerpo del alta, o sus errores por campo. */
  parse: (values: Record<F, string>) => { request: T } | { errors: Partial<Record<F, string>> }
  /** Lo que identifica a la fila; dos iguales en el archivo son un error, salvo con `repeated`. El servidor compara lo mismo con lo guardado. */
  identity: (request: T) => { key: string; field: F }
  /** Si dos filas iguales son válidas: la numera (2, 3…) para que el servidor las distinga. */
  repeated?: (request: T, occurrence: number) => T
  /** Las que devuelve `true` se envían primero. */
  first?: (request: T) => boolean
}

export type RowError = { column: string; message: string }
export type CheckedRow<F extends string, T> = { number: number; values: Record<F, string> } & (
  | { status: 'new' | 'existing'; request: T }
  | { status: 'error'; errors: RowError[] }
)
export type CheckedFile<F extends string, T> = { rows: CheckedRow<F, T>[]; ignored: string[] }

export const MAX_FILE_BYTES = 5 * 1024 * 1024
export const FILE_TOO_BIG = t('tooBig')
const BATCH_ROWS = 100
/** El gateway admite cuerpos de 256 KB. */
const BATCH_BYTES = 200_000

/** Lee y comprueba el archivo, sin registrar nada. Lanza `XlsxError` (mensaje para mostrar) o `ApiError`. */
export async function checkFile<F extends string, T>(file: File, spec: ImportSpec<F, T>, send: SendRows<T>): Promise<CheckedFile<F, T>> {
  if (file.size > MAX_FILE_BYTES) throw new XlsxError(FILE_TOO_BIG)
  const { rows: raw, ignored } = readContent(await readXlsx(await file.arrayBuffer()), spec.columns)
  const rows = checkRows(raw, spec)
  for (let pending of batches(rows)) {
    // Un rechazo no dice nada de las demás filas del lote: se vuelve a comprobar sin las rechazadas.
    while (pending.length > 0) {
      try {
        const { existingRows } = await send(pending.map((i) => (rows[i] as { request: T }).request), true)
        for (const position of existingRows) rows[pending[position]] = { ...rows[pending[position]], status: 'existing' } as CheckedRow<F, T>
        break
      } catch (error) {
        const rejected = rejectedRows(error, spec.columns, pending.length)
        if (rejected.size === 0) throw error
        rejected.forEach((errors, position) => {
          const { number, values } = rows[pending[position]]
          rows[pending[position]] = { number, values, status: 'error', errors }
        })
        pending = pending.filter((_, position) => !rejected.has(position))
      }
    }
  }
  return { rows, ignored }
}

function checkRows<F extends string, T>(raw: readonly RawRow<F>[], spec: ImportSpec<F, T>): CheckedRow<F, T>[] {
  const seen = new Map<string, number>()
  const times = new Map<string, number>()
  return raw.map(({ number, values, errors }) => {
    const parsed = spec.parse(values)
    // El valor no reconocido explica mejor el fallo que la regla que incumple el campo vacío.
    const problems: Partial<Record<string, string>> = { ...('errors' in parsed ? parsed.errors : {}), ...errors }
    if ('request' in parsed && Object.keys(errors).length === 0) {
      const { key, field } = spec.identity(parsed.request)
      const previous = seen.get(key)
      const occurrence = (times.get(key) ?? 0) + 1
      times.set(key, occurrence)
      if (previous !== undefined && spec.repeated) {
        return { number, values, status: 'new', request: spec.repeated(parsed.request, occurrence) }
      }
      if (previous === undefined) {
        seen.set(key, number)
        return { number, values, status: 'new', request: parsed.request }
      }
      Object.assign(problems, { [field]: t('repeated', { row: previous }) })
    }
    return { number, values, status: 'error', errors: named(problems, spec.columns) }
  })
}

const named = (errors: Readonly<Partial<Record<string, string>>>, columns: readonly ImportColumn[]): RowError[] =>
  Object.entries(errors).map(([field, message]) => ({ column: columns.find((c) => c.field === field)?.header ?? field, message: message ?? '' }))

/** `rows[3].taxId: …` de un 400 → los errores de cada posición del lote. */
function rejectedRows(error: unknown, columns: readonly ImportColumn[], batchSize: number): Map<number, RowError[]> {
  const rejected = new Map<number, RowError[]>()
  if (!isApiError(error) || error.status !== 400) return rejected
  for (const [path, message] of Object.entries(error.fieldErrors)) {
    const match = /^rows\[(\d+)\]\.(.+)$/.exec(path)
    const position = Number(match?.[1])
    if (!match || position >= batchSize) continue
    rejected.set(position, [...rejected.get(position) ?? [], ...named({ [match[2]]: message }, columns)])
  }
  return rejected
}

/** Índices de las filas nuevas en lotes que el gateway admite. */
function batches<F extends string, T>(rows: readonly CheckedRow<F, T>[], first?: (request: T) => boolean): number[][] {
  const result: number[][] = []
  let bytes = 0
  const indexes = rows.flatMap((row, i) => (row.status === 'new' ? [{ i, request: row.request }] : []))
  if (first) indexes.sort((a, b) => Number(first(b.request)) - Number(first(a.request)))
  for (const { i, request } of indexes) {
    const size = new TextEncoder().encode(JSON.stringify(request)).length
    const current = result.at(-1)
    if (current && current.length < BATCH_ROWS && bytes + size <= BATCH_BYTES) {
      current.push(i)
      bytes += size
    } else {
      result.push([i])
      bytes = size
    }
  }
  return result
}

/**
 * Registra las filas nuevas por lotes; cada lote es todo o nada. Si uno falla, los anteriores quedan registrados y
 * repetirlo entero no duplica: el servidor omite lo que ya existe.
 *
 * @param onProgress filas ya enviadas
 */
export async function importRows<F extends string, T>(rows: readonly CheckedRow<F, T>[], spec: ImportSpec<F, T>,
  send: SendRows<T>, onProgress: (sent: number) => void): Promise<void> {
  let sent = 0
  for (const batch of batches(rows, spec.first)) {
    await send(batch.map((i) => (rows[i] as { request: T }).request), false)
    sent += batch.length
    onProgress(sent)
  }
}
