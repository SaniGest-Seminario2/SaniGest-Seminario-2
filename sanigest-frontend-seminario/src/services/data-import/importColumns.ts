import type { SheetRow } from '@/shared/lib/xlsx/readXlsx'
import type { TemplateSheet } from '@/shared/lib/xlsx/writeXlsx'
import { XlsxError } from '@/shared/lib/xlsx/zip'
import { resources, translator, type Namespace } from '@/shared/i18n'

const t = translator('imports')
const common = translator('common')

/** Column of the file being imported. `F` are the fields of the creation form. */
export type ImportColumn<F extends string = string> = {
  field: F
  /** The template's header. */
  header: string
  /** Other headers that are also recognized, to import one's own list without redoing it. */
  aliases?: readonly string[]
  required?: boolean
  /** What to put, for the instructions sheet. */
  help: string
  example: string
  width: number
  /** Documents and codes: they keep the leading zeros. */
  text?: boolean
  /** Accepted values: the system's, its name on screen and other ways of writing it. */
  options?: readonly ImportOption[]
  /** Values the template proposes; any other one is accepted. */
  suggestions?: readonly string[]
  /** How it is shown when reviewing it, if it is not as it comes in the file (Excel stores dates as numbers). */
  show?: (value: string) => string
}
export type ImportOption = { value: string; label: string; aliases?: readonly string[] }

export type RawRow<F extends string> = {
  /** Row number in Excel. */
  number: number
  /** With the options already translated to their value; `''` if the cell is empty or there is no column. */
  values: Record<F, string>
  /** Fields with a value that is not among the accepted ones. */
  errors: Partial<Record<F, string>>
}
export type SheetContent<F extends string> = {
  rows: RawRow<F>[]
  /** Headers that do not correspond to any field. */
  ignored: string[]
}

export const MAX_ROWS = 2000
export const EMPTY_FILE = t('emptyFile')
export const TOO_MANY_ROWS = t('tooManyRows', { max: MAX_ROWS })
export const quoteText = (name: string) => t('quoted', { text: name })
export const missingColumns = (names: readonly string[]) =>
  t('missing', { count: names.length, columns: names.map(quoteText).join(', ') })
/** Excel's limit for the list of a dropdown. */
const DROPDOWN_MAX = 255
/** There may be a title above the headers. */
const HEADER_SEARCH_ROWS = 10

/** Without uppercase, accents, symbols or clarifications in parentheses: `"Código (SKU) *"` → `"codigo"`. */
export const normalizeForMatching = (text: string) => text.normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase()
  .replace(/\([^)]*\)/g, ' ').replace(/[^a-z0-9%]+/g, ' ').trim()

/** @throws XlsxError if columns or rows are missing, or there are too many rows */
export function readContent<F extends string>(sheet: readonly SheetRow[], columns: readonly ImportColumn<F>[]): SheetContent<F> {
  const fieldOf = new Map(columns.flatMap((column) => [column.header, ...column.aliases ?? []].map((name) => [normalizeForMatching(name), column.field] as const)))
  const required = columns.filter((column) => column.required)
  const candidates = sheet.slice(0, HEADER_SEARCH_ROWS).map((row) => {
    const positions = new Map<F, number>()
    const ignored: string[] = []
    row.cells.forEach((text, index) => {
      const field = fieldOf.get(normalizeForMatching(text))
      if (field !== undefined && !positions.has(field)) positions.set(field, index)
      else if (text) ignored.push(text)
    })
    return { positions, ignored }
  })
  const missingIn = (positions: ReadonlyMap<F, number>) => required.filter((importColumn) => !positions.has(importColumn.field)).map((importColumn) => importColumn.header)
  const recognizes = ({ positions }: { positions: ReadonlyMap<F, number> }) => positions.size > 0 && missingIn(positions).length === 0
  const headerIndex = candidates.findIndex(recognizes)
  if (headerIndex < 0) {
    // What is missing is reported from the row that looks most like headers.
    const best = candidates.reduce((left, right) => (right.positions.size > left.positions.size ? right : left), { positions: new Map<F, number>(), ignored: [] })
    const missing = missingIn(best.positions)
    throw new XlsxError(missingColumns(missing.length > 0 ? missing : columns.map((column) => column.header)))
  }
  const { positions, ignored } = candidates[headerIndex]
  const rows = sheet.slice(headerIndex + 1)
  if (rows.length === 0) throw new XlsxError(EMPTY_FILE)
  if (rows.length > MAX_ROWS) throw new XlsxError(TOO_MANY_ROWS)
  return { rows: rows.map((row) => readRow(row, columns, positions)), ignored }
}

function readRow<F extends string>(row: SheetRow, columns: readonly ImportColumn<F>[], positions: ReadonlyMap<F, number>): RawRow<F> {
  const values = {} as Record<F, string>
  const errors: Partial<Record<F, string>> = {}
  for (const { field, options } of columns) {
    const position = positions.get(field)
    const text = position === undefined ? '' : row.cells[position] ?? ''
    const option = options?.find(({ value, label, aliases = [] }) => [value, label, ...aliases].some((name) => normalizeForMatching(name) === normalizeForMatching(text)))
    if (options && text !== '' && !option) {
      errors[field] = t('invalidOption', { text: text.slice(0, 40), options: options.map((option) => option.label).join(', ') })
    }
    values[field] = options ? option?.value ?? '' : text
  }
  return { number: row.number, values, errors }
}

/** Names the company writes may not fit in an Excel dropdown: then the column goes without one. */
const dropdownOf = (names: readonly string[]) =>
  (names.length > 0 && names.join(',').length <= DROPDOWN_MAX && !names.some((name) => name.includes(',')) ? names : undefined)

/** Sheets of the template: the one to fill in (without examples, which would end up imported) and the instructions. */
export function templateSheets(name: string, columns: readonly ImportColumn[]): TemplateSheet[] {
  return [
    {
      name,
      columns: columns.map(({ header, required, width, text, options, suggestions }) => ({
        header: required ? `${header} *` : header, width, text: text || options !== undefined || suggestions !== undefined,
        ...(suggestions ? { options: dropdownOf(suggestions), open: true } : { options: options?.map((option) => option.label) }),
      })),
    },
    {
      name: t('instructions'),
      columns: [{ header: t('column'), width: 28 }, { header: t('mandatory'), width: 12 }, { header: t('whatToEnter'), width: 80 }, { header: t('example'), width: 34 }],
      rows: columns.map(({ header, required, help, example, options, suggestions = options?.map((option) => option.label) }) => [
        header, common(required ? 'yes' : 'no'),
        suggestions?.length ? t('withValues', { help, options: suggestions.join(', ') }) : help, example,
      ]),
    },
  ]
}

type ColumnKey = Extract<keyof typeof resources.es.imports, `col_${string}`> extends `col_${infer K}` ? K : never
type HelpKey = Extract<keyof typeof resources.es.imports, `help_${string}`> extends `help_${infer K}` ? K : never

/** A text in each language: a file made in Spanish is imported the same with the screen in English, and vice versa. */
export const inEveryLanguage = (namespace: Namespace, key: string): string[] => Object.values(resources)
  .flatMap((language) => (language[namespace] as Readonly<Record<string, string>>)[key]?.split('|') ?? [])

/** A column's header (`col_`), other names that are recognized (`alias_`, separated by `|`) and help (`help_`). */
export const columnTexts = (key: ColumnKey, help = key as HelpKey) => ({
  header: t(`col_${key}`),
  aliases: [...inEveryLanguage('imports', `col_${key}`), ...inEveryLanguage('imports', `alias_${key}`)],
  help: t(`help_${help}`),
})

/** Other ways of writing an enum's values: its name (`prefix_VALUE`) and its `alias_prefix_VALUE`, in each language. */
export function optionNames(namespace: Namespace, prefix: string): Record<string, string[]> {
  const values = Object.keys(resources.es[namespace]).filter((key) => key.startsWith(`${prefix}_`))
  return Object.fromEntries(values.map((key) => [
    key.slice(prefix.length + 1), [...inEveryLanguage(namespace, key), ...inEveryLanguage('imports', `alias_${key}`)],
  ]))
}

/** An enum's labels → options, with the other ways of writing each one. */
export const optionsOf = <T extends string>(labels: Readonly<Record<T, string>>, aliases: Partial<Record<T, readonly string[]>> = {}): ImportOption[] =>
  (Object.keys(labels) as T[]).map((value) => ({ value, label: labels[value], aliases: aliases[value] }))
