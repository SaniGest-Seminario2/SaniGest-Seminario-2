/// <reference types="node" />
import { readFileSync } from 'node:fs'
import { describe, expect, it } from 'vitest'
import es from '@/shared/i18n/es/audit'
import { fieldLabel, isHidden, isOneSided, valueText, type AuditNames } from './changeTexts'
import { parseLine } from './lineText'

const NAMES: AuditNames = { warehouse: (id) => (id === 'w1' ? 'Almacén norte' : null), account: (id) => (id === 'a1' ? 'Banco Popular' : null) }

describe('values', () => {
  it.each([
    ['SALES_INVOICE', 'total', '45000.00', 'RD$ 45,000.00'],
    ['SALES_INVOICE', 'status', 'DRAFT', 'Borrador'],
    ['SALES_INVOICE', 'receiptType', 'CREDITO_FISCAL', 'Crédito fiscal'],
    ['SALES_INVOICE', 'issueDate', '2026-12-05', '05/12/2026'],
    ['PURCHASE', 'status', 'REGISTERED', 'Registrada'],
    ['PURCHASE', 'receiptType', 'GASTOS_MENORES', 'Gastos menores'],
    ['CUSTOMER', 'receiptType', 'TAX_CREDIT', 'Crédito fiscal'],
    ['CUSTOMER', 'type', 'LEGAL_ENTITY', 'Persona jurídica'],
    ['SUPPLIER', 'category', 'TECHNOLOGY_EQUIPMENT', 'Equipos tecnológicos'],
    ['SUPPLIER', 'creditTermDays', '30', '30 días'],
    ['PRODUCT', 'taxRate', '18.00', '18%'],
    ['PRODUCT', 'trackInventory', 'true', 'Sí'],
    ['PRODUCT', 'units', 'BOX: 12 (746001); PACKAGE: 6', 'Caja de 12 (746001); Paquete de 6'],
    ['PRODUCT', 'minStock', '5.0000', '5'],
    ['PRODUCT', 'warehouseId', 'w1', 'Almacén norte'],
    ['MONEY_ACCOUNT', 'name', 'PETTY_CASH', 'Caja chica'],
    ['MONEY_ACCOUNT', 'name', 'Banco Popular', 'Banco Popular'],
    ['MONEY_MOVEMENT', 'category', 'BANK_FEES', 'Comisiones bancarias'],
    ['MONEY_MOVEMENT', 'accountId', 'a1', 'Banco Popular'],
    ['MONEY_MOVEMENT', 'accountId', 'a2', 'No disponible'],
    ['MEMBERSHIP', 'role', 'CASHIER', 'Cajero'],
    ['MONTH', 'form', 'IT1', 'IT-1'],
    // Nothing to translate, and a code from a newer server.
    ['CUSTOMER', 'notes', 'Paga los viernes', 'Paga los viernes'],
    ['SALES_INVOICE', 'paymentMethod', 'CRYPTO', 'CRYPTO'],
    [null, 'total', '1.00', 'RD$ 1.00'],
  ])('%s.%s %s → %s', (documentType, field, value, text) => {
    expect(valueText(field, value, documentType, NAMES)).toBe(text)
  })
})

describe('lines of a document', () => {
  it('the product goes in the name of the change and the rest in the value', () => {
    const change = { field: 'lines.p1', before: null, after: 'Laptop | 2 x 1500.50 | -10% | +18% | L-7' }
    expect(fieldLabel(change)).toBe('Línea: Laptop')
    expect(valueText(change.field, change.after, 'SALES_INVOICE', NAMES)).toBe('2 × RD$ 1,500.50 · descuento 10% · ITBIS 18% · L-7')
  })
  it('a price changed by hand says both prices', () => {
    expect(valueText('lines.p1', 'Laptop | 1 x 40000.00 | =45000.00', 'SALES_INVOICE', NAMES))
      .toBe('1 × RD$ 40,000.00 · precio cambiado a mano, era RD$ 45,000.00')
  })
  it('a name with the separator, and a text cut by the server', () => {
    expect(parseLine('Cable | rojo | 3')).toEqual({ product: 'Cable | rojo', detail: '3' })
    expect(parseLine('Un nombre larguísimo…')).toEqual({ product: 'Un nombre larguísimo…', detail: '' })
  })
  it('says what was received and what was returned', () => {
    expect(fieldLabel({ field: 'received.p1', before: null, after: 'Laptop | 2' })).toBe('Recibido: Laptop')
    expect(fieldLabel({ field: 'returned.p1.2', before: 'Laptop | 2', after: null })).toBe('Devuelto: Laptop')
  })
})

it('tells apart what changed from what appeared and from what is private', () => {
  expect(isHidden({ field: 'email', before: null, after: null })).toBe(true)
  expect(isOneSided({ changes: [{ field: 'name', before: null, after: 'Ana' }] })).toBe(true)
  expect(isOneSided({ changes: [{ field: 'name', before: null, after: 'Ana' }, { field: 'total', before: '1.00', after: null }] })).toBe(false)
})

it('a field this version does not know gets a general name', () => {
  expect(fieldLabel({ field: 'somethingNew', before: null, after: '1' })).toBe('Otro dato')
})

const SERVICES = new URL('../../../../SaniGest-Seminario-2/services/', import.meta.url)
const SOURCES = [
  'billing-service/src/main/java/com/sanigest/billing/mappers/AuditSnapshotMapper.java',
  'billing-service/src/main/java/com/sanigest/billing/messaging/outbox/DocumentAuditOutbox.java',
  'purchasing-service/src/main/java/com/sanigest/purchasing/mappers/AuditSnapshotMapper.java',
  'purchasing-service/src/main/java/com/sanigest/purchasing/messaging/outbox/DocumentAuditOutbox.java',
  'customer-service/src/main/java/com/sanigest/customer/mappers/AuditSnapshotMapper.java',
  'catalog-service/src/main/java/com/sanigest/catalog/mappers/AuditSnapshotMapper.java',
  'catalog-service/src/main/java/com/sanigest/catalog/inventory/mappers/StockAuditSnapshotMapper.java',
  'catalog-service/src/main/java/com/sanigest/catalog/inventory/messaging/outbox/StockAuditOutbox.java',
]

/** Without its name, a field would be shown as "Otro dato". */
it.each(SOURCES)('every field that %s records has a name', (source) => {
  const code = readFileSync(new URL(source, SERVICES), 'utf8')
  const fields = [...code.matchAll(/\.with(?:Positive|Hidden|Masked)?\("(\w+)"/g)].map(([, field]) => field)
  expect(fields.length).toBeGreaterThan(0)
  expect(fields.filter((field) => !Object.hasOwn(es, `field_${field}`))).toEqual([])
})
