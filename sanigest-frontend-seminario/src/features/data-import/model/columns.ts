import type { SheetRow } from '@/shared/lib/xlsx/readXlsx'
import type { TemplateSheet } from '@/shared/lib/xlsx/writeXlsx'
import { XlsxError } from '@/shared/lib/xlsx/zip'
import { resources, translator, type Namespace } from '@/shared/i18n'

const t = translator('imports')
const common = translator('common')

/** Columna del archivo que se importa. `F` son los campos del formulario del alta. */
export type ImportColumn<F extends string = string> = {
  field: F
  /** Encabezado de la plantilla. */
  header: string
  /** Otros encabezados que también se reconocen, para importar un listado propio sin rehacerlo. */
  aliases?: readonly string[]
  required?: boolean
  /** Qué poner, para la hoja de instrucciones. */
  help: string
  example: string
  width: number
  /** Documentos y códigos: conservan los ceros a la izquierda. */
  text?: boolean
  /** Valores admitidos: el del sistema, su nombre en pantalla y otras formas de escribirlo. */
  options?: readonly ImportOption[]
  /** Cómo se muestra al revisarlo, si no es como viene en el archivo (Excel guarda las fechas como números). */
  show?: (value: string) => string
}
export type ImportOption = { value: string; label: string; aliases?: readonly string[] }

export type RawRow<F extends string> = {
  /** Número de fila en Excel. */
  number: number
  /** Con las opciones ya traducidas a su valor; `''` si la celda está vacía o no hay columna. */
  values: Record<F, string>
  /** Campos con un valor que no está entre los admitidos. */
  errors: Partial<Record<F, string>>
}
export type SheetContent<F extends string> = {
  rows: RawRow<F>[]
  /** Encabezados que no corresponden a ningún campo. */
  ignored: string[]
}

export const MAX_ROWS = 2000
export const EMPTY_FILE = t('emptyFile')
export const TOO_MANY_ROWS = t('tooManyRows', { max: MAX_ROWS })
export const quoted = (name: string) => t('quoted', { text: name })
export const missingColumns = (names: readonly string[]) =>
  t('missing', { count: names.length, columns: names.map(quoted).join(', ') })
/** Puede haber un título encima de los encabezados. */
const HEADER_SEARCH_ROWS = 10

/** Sin mayúsculas, tildes, signos ni aclaraciones entre paréntesis: `"Código (SKU) *"` → `"codigo"`. */
export const fold = (text: string) => text.normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase()
  .replace(/\([^)]*\)/g, ' ').replace(/[^a-z0-9%]+/g, ' ').trim()

/** @throws XlsxError si faltan columnas o filas, o sobran filas */
export function readContent<F extends string>(sheet: readonly SheetRow[], columns: readonly ImportColumn<F>[]): SheetContent<F> {
  const fieldOf = new Map(columns.flatMap((c) => [c.header, ...c.aliases ?? []].map((name) => [fold(name), c.field] as const)))
  const required = columns.filter((c) => c.required)
  const candidates = sheet.slice(0, HEADER_SEARCH_ROWS).map((row) => {
    const positions = new Map<F, number>()
    const ignored: string[] = []
    row.cells.forEach((text, i) => {
      const field = fieldOf.get(fold(text))
      if (field !== undefined && !positions.has(field)) positions.set(field, i)
      else if (text) ignored.push(text)
    })
    return { positions, ignored }
  })
  const missingIn = (positions: ReadonlyMap<F, number>) => required.filter((c) => !positions.has(c.field)).map((c) => c.header)
  const headerIndex = candidates.findIndex(({ positions }) => missingIn(positions).length === 0)
  if (headerIndex < 0) {
    // Se informa de lo que falta en la fila que más se parece a unos encabezados.
    const best = candidates.reduce((a, b) => (b.positions.size > a.positions.size ? b : a), { positions: new Map<F, number>(), ignored: [] })
    throw new XlsxError(missingColumns(missingIn(best.positions)))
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
    const option = options?.find(({ value, label, aliases = [] }) => [value, label, ...aliases].some((name) => fold(name) === fold(text)))
    if (options && text !== '' && !option) {
      errors[field] = t('invalidOption', { text: text.slice(0, 40), options: options.map((o) => o.label).join(', ') })
    }
    values[field] = options ? option?.value ?? '' : text
  }
  return { number: row.number, values, errors }
}

/** Hojas de la plantilla: la que se rellena (sin ejemplos, que acabarían importados) y las instrucciones. */
export function templateSheets(name: string, columns: readonly ImportColumn[]): TemplateSheet[] {
  return [
    {
      name,
      columns: columns.map(({ header, required, width, text, options }) => ({
        header: required ? `${header} *` : header, width, text: text || options !== undefined, options: options?.map((o) => o.label),
      })),
    },
    {
      name: t('instructions'),
      columns: [{ header: t('column'), width: 28 }, { header: t('mandatory'), width: 12 }, { header: t('whatToEnter'), width: 80 }, { header: t('example'), width: 34 }],
      rows: columns.map(({ header, required, help, example, options }) => [
        header, common(required ? 'yes' : 'no'),
        options ? t('withValues', { help, options: options.map((o) => o.label).join(', ') }) : help, example,
      ]),
    },
  ]
}

type ColumnKey = Extract<keyof typeof resources.es.imports, `col_${string}`> extends `col_${infer K}` ? K : never
type HelpKey = Extract<keyof typeof resources.es.imports, `help_${string}`> extends `help_${infer K}` ? K : never

/** Un texto en cada idioma: un archivo hecho en español se importa igual con la pantalla en inglés, y al revés. */
export const inEveryLanguage = (namespace: Namespace, key: string): string[] => Object.values(resources)
  .flatMap((language) => (language[namespace] as Readonly<Record<string, string>>)[key]?.split('|') ?? [])

/** Encabezado (`col_`), otros nombres que se reconocen (`alias_`, separados por `|`) y ayuda (`help_`) de una columna. */
export const columnTexts = (key: ColumnKey, help = key as HelpKey) => ({
  header: t(`col_${key}`),
  aliases: [...inEveryLanguage('imports', `col_${key}`), ...inEveryLanguage('imports', `alias_${key}`)],
  help: t(`help_${help}`),
})

/** Otras formas de escribir los valores de un enum: su nombre (`prefix_VALOR`) y sus `alias_prefix_VALOR`, en cada idioma. */
export function optionNames(namespace: Namespace, prefix: string): Record<string, string[]> {
  const values = Object.keys(resources.es[namespace]).filter((key) => key.startsWith(`${prefix}_`))
  return Object.fromEntries(values.map((key) => [
    key.slice(prefix.length + 1), [...inEveryLanguage(namespace, key), ...inEveryLanguage('imports', `alias_${key}`)],
  ]))
}

/** Etiquetas de un enum → opciones, con las otras formas de escribir cada una. */
export const optionsOf = <T extends string>(labels: Readonly<Record<T, string>>, aliases: Partial<Record<T, readonly string[]>> = {}): ImportOption[] =>
  (Object.keys(labels) as T[]).map((value) => ({ value, label: labels[value], aliases: aliases[value] }))
