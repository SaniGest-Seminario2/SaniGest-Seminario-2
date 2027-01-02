import { createZip } from './zip'

export type TemplateColumn = {
  header: string
  /** Width in characters. */
  width: number
  /** Text format: it keeps the leading zeros of documents and codes. */
  text?: boolean
  /** Dropdown list. All together, up to 255 characters (Excel's limit) and without commas. */
  options?: readonly string[]
  /** The list only proposes: another value can be typed. */
  open?: boolean
}
export type TemplateSheet = { name: string; columns: readonly TemplateColumn[]; rows?: readonly (readonly string[])[] }

export const XLSX_TYPE = 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet'
/** Rows with a dropdown list. */
const LAST_ROW = 2001
const HEAD = '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>\n'
const MAIN = 'http://schemas.openxmlformats.org/spreadsheetml/2006/main'
const RELATIONS = 'http://schemas.openxmlformats.org/officeDocument/2006/relationships'
const PACKAGE = 'http://schemas.openxmlformats.org/package/2006'
const CONTENT = 'application/vnd.openxmlformats-officedocument.spreadsheetml'

/** Styles: 0 general, 1 header, 2 text, 3 text with line wrapping. */
const STYLES = `${HEAD}<styleSheet xmlns="${MAIN}"><fonts count="2"><font><sz val="11"/><name val="Calibri"/></font>`
  + '<font><b/><sz val="11"/><name val="Calibri"/></font></fonts><fills count="3"><fill><patternFill patternType="none"/></fill>'
  + '<fill><patternFill patternType="gray125"/></fill><fill><patternFill patternType="solid"><fgColor rgb="FFE2E8F0"/></patternFill>'
  + '</fill></fills><borders count="1"><border/></borders><cellStyleXfs count="1"><xf/></cellStyleXfs><cellXfs count="4">'
  + '<xf xfId="0"/><xf xfId="0" fontId="1" fillId="2" applyFont="1" applyFill="1"/><xf xfId="0" numFmtId="49" applyNumberFormat="1"/>'
  + '<xf xfId="0" numFmtId="49" applyNumberFormat="1" applyAlignment="1"><alignment vertical="top" wrapText="1"/></xf>'
  + '</cellXfs></styleSheet>'

const escapeXml = (text: string) =>
  text.replaceAll('&', '&amp;').replaceAll('<', '&lt;').replaceAll('>', '&gt;').replaceAll('"', '&quot;')

function columnName(index: number): string {
  const letter = String.fromCharCode(65 + (index % 26))
  return index < 26 ? letter : columnName(Math.floor(index / 26) - 1) + letter
}

const rowXml = (number: number, values: readonly string[], style: number) =>
  `<row r="${number}">${values.map((value, index) => (value === '' ? ''
    : `<c r="${columnName(index)}${number}" s="${style}" t="inlineStr"><is><t xml:space="preserve">${escapeXml(value)}</t></is></c>`)).join('')}</row>`

function sheetXml({ columns, rows = [] }: TemplateSheet): string {
  const lists = columns.flatMap(({ options, open }, index) => (options
    ? [`<dataValidation type="list" allowBlank="1" showErrorMessage="${open ? 0 : 1}" sqref="${columnName(index)}2:${columnName(index)}${LAST_ROW}">`
      + `<formula1>"${escapeXml(options.join(','))}"</formula1></dataValidation>`]
    : []))
  return `${HEAD}<worksheet xmlns="${MAIN}"><sheetViews><sheetView workbookViewId="0"><pane ySplit="1" topLeftCell="A2" `
    + 'activePane="bottomLeft" state="frozen"/></sheetView></sheetViews><cols>'
    + columns.map((column, index) => `<col min="${index + 1}" max="${index + 1}" width="${column.width}" customWidth="1" style="${column.text ? 2 : 0}"/>`).join('')
    + `</cols><sheetData>${rowXml(1, columns.map((column) => column.header), 1)}${rows.map((row, index) => rowXml(index + 2, row, 3)).join('')}</sheetData>`
    + (lists.length > 0 ? `<dataValidations count="${lists.length}">${lists.join('')}</dataValidations>` : '') + '</worksheet>'
}

/** Workbook with fixed headers in the first row of each sheet. */
export function writeXlsx(sheets: readonly TemplateSheet[]): Uint8Array<ArrayBuffer> {
  const renderEachSheet = (render: (sheet: TemplateSheet, id: number) => string) => sheets.map((sheet, index) => render(sheet, index + 1)).join('')
  return createZip({
    '[Content_Types].xml': `${HEAD}<Types xmlns="${PACKAGE}/content-types">`
      + '<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>'
      + '<Default Extension="xml" ContentType="application/xml"/>'
      + `<Override PartName="/xl/workbook.xml" ContentType="${CONTENT}.sheet.main+xml"/>`
      + `<Override PartName="/xl/styles.xml" ContentType="${CONTENT}.styles+xml"/>`
      + `${renderEachSheet((_, id) => `<Override PartName="/xl/worksheets/sheet${id}.xml" ContentType="${CONTENT}.worksheet+xml"/>`)}</Types>`,
    '_rels/.rels': `${HEAD}<Relationships xmlns="${PACKAGE}/relationships">`
      + `<Relationship Id="rId1" Type="${RELATIONS}/officeDocument" Target="xl/workbook.xml"/></Relationships>`,
    'xl/workbook.xml': `${HEAD}<workbook xmlns="${MAIN}" xmlns:r="${RELATIONS}"><sheets>`
      + `${renderEachSheet(({ name }, id) => `<sheet name="${escapeXml(name)}" sheetId="${id}" r:id="rId${id}"/>`)}</sheets></workbook>`,
    'xl/_rels/workbook.xml.rels': `${HEAD}<Relationships xmlns="${PACKAGE}/relationships">`
      + renderEachSheet((_, id) => `<Relationship Id="rId${id}" Type="${RELATIONS}/worksheet" Target="worksheets/sheet${id}.xml"/>`)
      + `<Relationship Id="rId${sheets.length + 1}" Type="${RELATIONS}/styles" Target="styles.xml"/></Relationships>`,
    'xl/styles.xml': STYLES,
    ...Object.fromEntries(sheets.map((sheet, index) => [`xl/worksheets/sheet${index + 1}.xml`, sheetXml(sheet)])),
  })
}
