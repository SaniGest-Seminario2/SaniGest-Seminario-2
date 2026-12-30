/// <reference types="node" />
import { readFileSync } from 'node:fs'
import { afterAll, expect, it, vi } from 'vitest'
import { resources } from '@/shared/i18n'
import { localizedCsv, translateMovementsCsv } from './exportCsv'

// The language is set when the modules load: it is chosen before the `import`s.
vi.hoisted(() => {
  vi.stubEnv('VITE_FEATURE_ENGLISH', 'true')
  vi.stubGlobal('localStorage', { getItem: () => 'en-US', setItem: () => {} })
})
afterAll(() => { vi.unstubAllEnvs(); vi.unstubAllGlobals() })

const HEADERS = ['Referencia', 'Fecha', 'Concepto', 'Categoría', 'Tipo', 'Origen', 'Medio', 'Importe', 'Cuenta', 'Cuenta de destino', 'Estado']
const csv = (...rows: string[][]) => `\uFEFF${rows.map((r) => r.map((v) => `"${v}"`).join(';')).join('\r\n')}`
const lines = (text: string) => text.split('\r\n')

it('traduce lo que pone el servidor', async () => {
  const file = new Blob([csv(HEADERS,
    ['COB-00001', '2027-01-12', 'Cobro de FAC-000001', 'Cobros de clientes', 'Ingreso', 'Cobros de clientes', 'Efectivo', '1234.50', 'Caja', '', 'Vigente'],
    ['PAG-00001', '2027-01-13', 'Pago de COM-000001', 'Electricidad', 'Egreso', 'Cuentas por pagar', 'No especificado', '200.00', 'No especificada', '', 'Anulado'],
  )], { type: 'text/csv' })
  const translated = await localizedCsv(file)
  expect(translated.type).toBe('text/csv')
  // Excel needs the mark at the beginning to read the accents.
  expect([...new Uint8Array(await translated.arrayBuffer()).slice(0, 4)]).toEqual([0xEF, 0xBB, 0xBF, 0x22])
  expect(lines(await translated.text())).toEqual([
    '"Reference";"Date";"Description";"Category";"Type";"Source";"Method";"Amount";"Account";"To account";"Status"',
    '"COB-00001";"2027-01-12";"Payment for FAC-000001";"Customer payments";"Income";"Customer payments";"Cash";"1234.50";"Caja";"";"Active"',
    '"PAG-00001";"2027-01-13";"Payment for COM-000001";"Electricity";"Expense";"Accounts payable";"Not specified";"200.00";"Not specified";"";"Voided"',
  ])
})

it('no toca lo que escribió una persona', () => {
  const concept = '\'=SUMA(A1); ""x""\r\n"";""Venta de contado'
  const result = translateMovementsCsv(csv(HEADERS,
    ['MOV-1', '2027-01-12', concept, '', 'Transferencia interna', 'Manual', '', '1.00', 'Efectivo', 'Tarjeta', 'Vigente'],
    ['MOV-2', '2027-01-12', 'Venta de contado', 'Otros ingresos', 'Ingreso', 'Manual', 'Tarjeta', '1.00', 'Cheque', '', 'Vigente']))
  expect(result).toContain(`"MOV-1";"2027-01-12";"${concept}";"";"Internal transfer";"Manual";"";"1.00";"Efectivo";"Tarjeta";"Active"\r\n`)
  expect(result).toContain('"MOV-2";"2027-01-12";"Venta de contado";"Other income";"Income";"Manual";"Card";"1.00";"Cheque";"";"Active"')
})

it('con otras columnas deja el archivo como llegó', () => {
  const other = csv([...HEADERS, 'Nueva'], ['x', '', '', '', 'Ingreso', '', '', '', '', '', '', ''])
  expect(translateMovementsCsv(other)).toBe(other)
})

it('conoce todos los textos de MovementCsv de billing-service', () => {
  const source = readFileSync(new URL('../../../../../SaniGest-Seminario-2/services/billing-service/src/main/java/com/sanigest/billing/mappers/MovementCsv.java', import.meta.url), 'utf8')
    .replace(/\/\*[\s\S]*?\*\//g, '')
  expect([.../HEADERS = List\.of\(([\s\S]*?)\);/.exec(source)![1].matchAll(/"([^"]+)"/g)].map((m) => m[1])).toEqual(HEADERS)
  const texts = [...source.matchAll(/"([A-ZÁÉÍÓÚ][^"\\]+)"/g)].map((m) => m[1])
  expect(texts.length).toBeGreaterThan(25)
  const known = Object.values(resources.es.movements)
  expect(texts.filter((text) => !HEADERS.includes(text) && !known.includes(text as never))).toEqual([])
})
