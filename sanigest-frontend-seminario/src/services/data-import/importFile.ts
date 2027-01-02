import { isApiError } from '@/errors/apiError'
import type { Schemas } from '@/types/api'
import { translator } from '@/shared/i18n'
import { readXlsx } from '@/shared/lib/xlsx/readXlsx'
import { XlsxError } from '@/shared/lib/xlsx/zip'
import { readContent, type ImportColumn, type RawRow } from './importColumns'

const t = translator('imports')

/** Response of `POST /{resource}/import`. `existingRows`: position in the batch of the ones skipped because they already existed. */
export type ImportResult = Schemas['ImportResultBody']
/** Sends a batch; it throws `ApiError`. With `validateOnly` it only checks. */
export type SendRows<T> = (rows: T[], validateOnly: boolean) => Promise<ImportResult>

export type ImportSpec<F extends string, T> = {
  columns: readonly ImportColumn<F>[]
  /** Values from the file → body of the creation, or its errors by field. */
  parse: (values: Record<F, string>) => { request: T } | { errors: Partial<Record<F, string>> }
  /** What identifies the row; two equal ones in the file are an error, except with `repeated`. The server compares the same thing with what is stored. */
  identity: (request: T) => { key: string; field: F }
  /** If two equal rows are valid: it numbers it (2, 3…) so that the server tells them apart. */
  repeated?: (request: T, occurrence: number) => T
  /** The ones that return `true` are sent first. */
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
/** The gateway accepts bodies of 256 KB. */
const BATCH_BYTES = 200_000

/** Reads and checks the file, without recording anything. It throws `XlsxError` (message to show) or `ApiError`. */
export async function checkFile<F extends string, T>(file: File, spec: ImportSpec<F, T>, send: SendRows<T>): Promise<CheckedFile<F, T>> {
  if (file.size > MAX_FILE_BYTES) throw new XlsxError(FILE_TOO_BIG)
  const { rows: raw, ignored } = readContent(await readXlsx(await file.arrayBuffer()), spec.columns)
  const rows = checkRows(raw, spec)
  for (let pending of splitInBatches(rows)) {
    // A rejection says nothing about the batch's other rows: it is checked again without the rejected ones.
    while (pending.length > 0) {
      try {
        const { existingRows } = await send(pending.map((index) => (rows[index] as { request: T }).request), true)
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
    // The unrecognized value explains the failure better than the rule the empty field breaks.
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
    return { number, values, status: 'error', errors: nameErrorColumns(problems, spec.columns) }
  })
}

const nameErrorColumns = (errors: Readonly<Partial<Record<string, string>>>, columns: readonly ImportColumn[]): RowError[] =>
  Object.entries(errors).map(([field, message]) => ({ column: columns.find((column) => column.field === field)?.header ?? field, message: message ?? '' }))

/** `rows[3].taxId: …` from a 400 → the errors of each position in the batch. */
function rejectedRows(error: unknown, columns: readonly ImportColumn[], batchSize: number): Map<number, RowError[]> {
  const rejected = new Map<number, RowError[]>()
  if (!isApiError(error) || error.status !== 400) return rejected
  for (const [path, message] of Object.entries(error.fieldErrors)) {
    const match = /^rows\[(\d+)\]\.(.+)$/.exec(path)
    const position = Number(match?.[1])
    if (!match || position >= batchSize) continue
    rejected.set(position, [...rejected.get(position) ?? [], ...nameErrorColumns({ [match[2]]: message }, columns)])
  }
  return rejected
}

/** Indexes of the new rows in batches the gateway accepts. */
function splitInBatches<F extends string, T>(rows: readonly CheckedRow<F, T>[], first?: (request: T) => boolean): number[][] {
  const result: number[][] = []
  let bytes = 0
  const indexes = rows.flatMap((row, index) => (row.status === 'new' ? [{ i: index, request: row.request }] : []))
  if (first) indexes.sort((left, right) => Number(first(right.request)) - Number(first(left.request)))
  for (const { i: index, request } of indexes) {
    const size = new TextEncoder().encode(JSON.stringify(request)).length
    const current = result.at(-1)
    if (current && current.length < BATCH_ROWS && bytes + size <= BATCH_BYTES) {
      current.push(index)
      bytes += size
    } else {
      result.push([index])
      bytes = size
    }
  }
  return result
}

/**
 * Records the new rows in batches; each batch is all or nothing. If one fails, the earlier ones stay recorded and
 * repeating it entirely does not duplicate: the server skips what already exists.
 *
 * @param onProgress rows already sent
 */
export async function importRows<F extends string, T>(rows: readonly CheckedRow<F, T>[], spec: ImportSpec<F, T>,
  send: SendRows<T>, onProgress: (sent: number) => void): Promise<void> {
  let sent = 0
  for (const batch of splitInBatches(rows, spec.first)) {
    await send(batch.map((index) => (rows[index] as { request: T }).request), false)
    sent += batch.length
    onProgress(sent)
  }
}
