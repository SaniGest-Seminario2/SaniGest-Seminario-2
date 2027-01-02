// @vitest-environment jsdom
import { readFileSync } from 'node:fs'
import { deflateRawSync } from 'node:zlib'
import { describe, expect, it } from 'vitest'
import { PROTECTED_OR_OLD, readXlsx } from './readXlsx'
import { writeXlsx } from './writeXlsx'
import { createZip, NOT_XLSX, openZip } from './zip'

const RELS = '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="a" Target="/xl/one.xml"/>'
  + '<Relationship Id="b" Target="worksheets/two.xml"/></Relationships>'
const createWorkbook = (sheet: string, strings = '') => createZip({
  'xl/workbook.xml': '<x:workbook xmlns:x="urn:m" xmlns:r="urn:r"><x:sheets><x:sheet name="Oculta" state="hidden" r:id="a"/><x:sheet name="Datos" r:id="b"/></x:sheets></x:workbook>',
  'xl/_rels/workbook.xml.rels': RELS,
  'xl/one.xml': '<worksheet><sheetData><row><c t="str"><v>oculta</v></c></row></sheetData></worksheet>',
  'xl/worksheets/two.xml': `<worksheet><sheetData>${sheet}</sheetData></worksheet>`,
  ...(strings && { 'xl/sharedStrings.xml': `<sst>${strings}</sst>` }),
}).buffer

describe('readXlsx', () => {
  it('reads a workbook saved by Excel: shared strings, numbers, formulas and empty rows', async () => {
    const file = readFileSync('src/test/clientes-excel.xlsx')
    const rows = await readXlsx(new Uint8Array(file).buffer)
    expect(rows.map((row) => row.number)).toEqual([1, 2, 3, 5])
    expect(rows[0].cells[0]).toBe('Nombre o razón social *')
    expect(rows[1].cells.slice(0, 4)).toEqual(['Distribuidora La Económica SRL', '', '401-00755-1', '809-555-1234'])
    expect(rows[2].cells.slice(0, 4)).toEqual(['Juan & Pérez', '', '113918205', '8095551234'])
    expect(rows[3].cells[0]).toBe('Fórmula SRL')
  })

  it('uses the first visible sheet and the numbers as Excel shows them', async () => {
    const rows = await readXlsx(createWorkbook('<row><c r="B1"><v>1250.5500000000002</v></c><c><v>1.13918205E8</v></c><c t="b"><v>1</v></c>'
      + '<c t="s"><v>0</v></c><c t="e"><v>#N/A</v></c><c><v>0.0000001</v></c></row><row r="9"><c t="inlineStr"><is><t> x </t></is></c></row><row r="10"/>',
    '<si><r><t>Ana </t></r><r><t>Pérez</t></r><rPh><t>no</t></rPh></si>'))
    expect(rows).toEqual([
      { number: 1, cells: ['', '1250.55', '113918205', 'Sí', 'Ana Pérez', '#N/A', '0.0000001'] },
      { number: 9, cells: ['x'] },
    ])
  })

  it('rejects with a clear message what is not an .xlsx', async () => {
    const text = new TextEncoder().encode('Nombre;Documento\nAna;1')
    await expect(readXlsx(text.buffer)).rejects.toThrow(NOT_XLSX)
    await expect(readXlsx(new ArrayBuffer(0))).rejects.toThrow(NOT_XLSX)
    await expect(readXlsx(createZip({ 'word/document.xml': '<a/>' }).buffer)).rejects.toThrow(NOT_XLSX)
    await expect(readXlsx(createWorkbook('<row>').slice(0))).rejects.toThrow(NOT_XLSX)
    const truncated = createWorkbook('').slice(40)
    await expect(readXlsx(truncated)).rejects.toThrow(NOT_XLSX)
    await expect(readXlsx(new Uint8Array([0xd0, 0xcf, 0x11, 0xe0, 0]).buffer)).rejects.toThrow(PROTECTED_OR_OLD)
  })

  it('stops at content that takes up too much space when decompressed', async () => {
    const bomb = deflateRawSync(new Uint8Array(40 * 1024 * 1024))
    const zip = createZip({ a: 'x'.repeat(bomb.length) })
    const view = new DataView(zip.buffer)
    const central = view.getUint32(zip.length - 6, true)
    zip.set(bomb, 31)
    view.setUint16(central + 10, 8, true)
    await expect(openZip(zip.buffer)('a')).rejects.toThrow(/demasiado contenido/)
  })
})

describe('writeXlsx', () => {
  it('writes sheets that read back the same, with lists and special characters', async () => {
    const file = writeXlsx([
      { name: 'A & B', columns: [{ header: 'Nombre <1>', width: 10 }, { header: 'Tipo', width: 5, options: ['Sí', 'No'] }], rows: [['"Ñandú" & Cía', '']] },
      { name: 'Otra', columns: [{ header: 'X', width: 5 }] },
    ])
    expect(await readXlsx(file.buffer)).toEqual([
      { number: 1, cells: ['Nombre <1>', 'Tipo'] }, { number: 2, cells: ['"Ñandú" & Cía'] },
    ])
    expect(await openZip(file.buffer)('xl/worksheets/sheet1.xml')).toContain('sqref="B2:B2001"><formula1>"Sí,No"</formula1>')
  })
})
