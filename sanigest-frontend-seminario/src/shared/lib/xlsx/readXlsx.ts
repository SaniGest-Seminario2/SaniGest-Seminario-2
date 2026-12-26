import { NOT_XLSX, openZip, XlsxError } from './zip'

/** Fila con contenido: `number` es la que muestra Excel; `cells`, los textos por columna (A = 0), vacíos si no hay. */
export type SheetRow = { number: number; cells: string[] }

export const PROTECTED_OR_OLD = 'El archivo es un .xls antiguo o tiene contraseña. En Excel, usa «Guardar como» y elige '
  + 'Libro de Excel (.xlsx), sin contraseña.'
const MAX_COLUMNS = 200
/** Contenedor de los `.xls` y de los `.xlsx` cifrados. */
const OLE_SIGNATURE = 0xd0cf11e0

const all = (parent: Document | Element, name: string) => [...parent.getElementsByTagNameNS('*', name)]

/**
 * Textos de la primera hoja visible. Los números llegan como los guarda Excel (`1250.5`), sin el formato de la celda;
 * de una fórmula se toma su último resultado.
 *
 * @throws XlsxError con un mensaje apto para mostrar
 */
export async function readXlsx(buffer: ArrayBuffer): Promise<SheetRow[]> {
  if (buffer.byteLength >= 4 && new DataView(buffer).getUint32(0) === OLE_SIGNATURE) throw new XlsxError(PROTECTED_OR_OLD)
  const zip = openZip(buffer)
  const xml = async (name: string) => {
    const text = await zip(name)
    return text === null ? null : parse(text)
  }
  const [workbook, relations, strings] = await Promise.all([
    xml('xl/workbook.xml'), xml('xl/_rels/workbook.xml.rels'), xml('xl/sharedStrings.xml'),
  ])
  if (!workbook || !relations) throw new XlsxError(NOT_XLSX)
  const first = all(workbook, 'sheet').find((sheet) => (sheet.getAttribute('state') ?? 'visible') === 'visible')
  // `r:id`: el prefijo lo elige quien escribe el archivo.
  const relationId = first && [...first.attributes].find((a) => a.localName === 'id')?.value
  const target = all(relations, 'Relationship').find((r) => r.getAttribute('Id') === relationId)?.getAttribute('Target')
  const sheet = target && await xml(target.startsWith('/') ? target.slice(1) : `xl/${target}`)
  if (!sheet) throw new XlsxError(NOT_XLSX)
  return readRows(sheet, strings ? all(strings, 'si').map(richText) : [])
}

function parse(text: string): Document {
  const doc = new DOMParser().parseFromString(text, 'application/xml')
  if (doc.getElementsByTagName('parsererror').length > 0) throw new XlsxError(NOT_XLSX)
  return doc
}

/** Texto de una celda, que puede venir en tramos con formato; sin las guías fonéticas (`rPh`). */
const richText = (item: Element) => all(item, 't')
  .filter((t) => (t.parentNode as Element).localName !== 'rPh').map((t) => t.textContent ?? '').join('')

function readRows(sheet: Document, strings: readonly string[]): SheetRow[] {
  const rows: SheetRow[] = []
  let number = 0
  for (const row of all(sheet, 'row')) {
    number = Number(row.getAttribute('r')) || number + 1
    const cells: string[] = []
    let column = -1
    for (const cell of all(row, 'c')) {
      column = columnOf(cell.getAttribute('r')) ?? column + 1
      if (column < MAX_COLUMNS) cells[column] = cellText(cell, strings).trim()
    }
    if (cells.some(Boolean)) rows.push({ number, cells: Array.from(cells, (text) => text ?? '') })
  }
  return rows
}

/** `"AB12"` → 27. */
function columnOf(reference: string | null): number | null {
  const letters = /^[A-Z]+/.exec(reference ?? '')?.[0]
  return letters ? [...letters].reduce((n, letter) => n * 26 + letter.charCodeAt(0) - 64, 0) - 1 : null
}

function cellText(cell: Element, strings: readonly string[]): string {
  const type = cell.getAttribute('t') ?? 'n'
  if (type === 'inlineStr') return richText(cell)
  const value = all(cell, 'v')[0]?.textContent ?? ''
  if (type === 's') return strings[Number(value)] ?? ''
  if (type === 'b') return value === '1' ? 'Sí' : 'No'
  return type === 'n' ? numberText(value) : value
}

/** Excel guarda 17 cifras (`1250.5500000000002`, `1.13918205E8`) y muestra 15: se usan las que muestra. */
function numberText(value: string): string {
  const number = Number(value)
  if (value === '' || !Number.isFinite(number)) return value
  return Number(number.toPrecision(15)).toLocaleString('en-US', { useGrouping: false, maximumFractionDigits: 20 })
}
