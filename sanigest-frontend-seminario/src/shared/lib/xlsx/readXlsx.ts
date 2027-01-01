import { translator } from '@/shared/i18n'
import { NOT_XLSX, openZip, XlsxError } from './zip'

const t = translator('imports')

/** Row with content: `number` is the one Excel shows; `cells`, the texts per column (A = 0), empty if there are none. */
export type SheetRow = { number: number; cells: string[] }

export const PROTECTED_OR_OLD = t('oldOrProtected')
const MAX_COLUMNS = 200
/** Container of the `.xls` files and of the encrypted `.xlsx` ones. */
const OLE_SIGNATURE = 0xd0cf11e0

const elementsNamed = (parent: Document | Element, name: string) => [...parent.getElementsByTagNameNS('*', name)]

/**
 * Texts of the first visible sheet. The numbers arrive as Excel stores them (`1250.5`), without the cell's format; of
 * a formula its last result is taken.
 *
 * @throws XlsxError with a message fit to be shown
 */
export async function readXlsx(buffer: ArrayBuffer): Promise<SheetRow[]> {
  if (buffer.byteLength >= 4 && new DataView(buffer).getUint32(0) === OLE_SIGNATURE) throw new XlsxError(PROTECTED_OR_OLD)
  const zip = openZip(buffer)
  const readXmlEntry = async (name: string) => {
    const text = await zip(name)
    return text === null ? null : parseXml(text)
  }
  const [workbook, relations, strings] = await Promise.all([
    readXmlEntry('xl/workbook.xml'), readXmlEntry('xl/_rels/workbook.xml.rels'), readXmlEntry('xl/sharedStrings.xml'),
  ])
  if (!workbook || !relations) throw new XlsxError(NOT_XLSX)
  const first = elementsNamed(workbook, 'sheet').find((sheet) => (sheet.getAttribute('state') ?? 'visible') === 'visible')
  // `r:id`: whoever writes the file chooses the prefix.
  const relationId = first && [...first.attributes].find((attr) => attr.localName === 'id')?.value
  const target = elementsNamed(relations, 'Relationship').find((element) => element.getAttribute('Id') === relationId)?.getAttribute('Target')
  const sheet = target && await readXmlEntry(target.startsWith('/') ? target.slice(1) : `xl/${target}`)
  if (!sheet) throw new XlsxError(NOT_XLSX)
  return readRows(sheet, strings ? elementsNamed(strings, 'si').map(richText) : [])
}

function parseXml(text: string): Document {
  const doc = new DOMParser().parseFromString(text, 'application/xml')
  if (doc.getElementsByTagName('parsererror').length > 0) throw new XlsxError(NOT_XLSX)
  return doc
}

/** Text of a cell, which may come in runs with format; without the phonetic guides (`rPh`). */
const richText = (item: Element) => elementsNamed(item, 't')
  .filter((element) => (element.parentNode as Element).localName !== 'rPh').map((element) => element.textContent ?? '').join('')

function readRows(sheet: Document, strings: readonly string[]): SheetRow[] {
  const rows: SheetRow[] = []
  let number = 0
  for (const row of elementsNamed(sheet, 'row')) {
    number = Number(row.getAttribute('r')) || number + 1
    const cells: string[] = []
    let column = -1
    for (const cell of elementsNamed(row, 'c')) {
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
  return letters ? [...letters].reduce((total, letter) => total * 26 + letter.charCodeAt(0) - 64, 0) - 1 : null
}

function cellText(cell: Element, strings: readonly string[]): string {
  const type = cell.getAttribute('t') ?? 'n'
  if (type === 'inlineStr') return richText(cell)
  const value = elementsNamed(cell, 'v')[0]?.textContent ?? ''
  if (type === 's') return strings[Number(value)] ?? ''
  if (type === 'b') return value === '1' ? 'Sí' : 'No'
  return type === 'n' ? numberText(value) : value
}

/** Excel stores 17 digits (`1250.5500000000002`, `1.13918205E8`) and shows 15: the ones it shows are used. */
function numberText(value: string): string {
  const number = Number(value)
  if (value === '' || !Number.isFinite(number)) return value
  return Number(number.toPrecision(15)).toLocaleString('en-US', { useGrouping: false, maximumFractionDigits: 20 })
}
