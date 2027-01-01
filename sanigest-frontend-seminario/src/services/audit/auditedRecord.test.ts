import { expect, it } from 'vitest'
import { recordName, recordPath } from './auditedRecord'

const NAMES = { warehouse: () => null, account: (id: string) => (id === 'a1' ? 'Caja chica' : null) }
const entry = { documentType: 'QUOTE', documentId: 'q1', documentNumber: 'COT-000001', action: 'UPDATED' }

it('links to the record if it has a page and still exists', () => {
  expect(recordPath(entry)).toBe('/invoices/quotes/q1')
  expect(recordPath({ ...entry, action: 'DELETED' })).toBeNull()
  expect(recordPath({ ...entry, documentType: 'CUSTOMER_PAYMENT' })).toBeNull()
  expect(recordPath({ ...entry, documentType: null })).toBeNull()
})

it('names what the company calls by its number, a module and a month', () => {
  expect(recordName(entry, NAMES)).toBe('COT-000001')
  expect(recordName({ documentType: 'MODULE', documentId: 'POS', documentNumber: null }, NAMES)).toBe('Punto de venta')
  expect(recordName({ documentType: 'MODULE', documentId: 'FUTURE', documentNumber: null }, NAMES)).toBeNull()
  expect(recordName({ documentType: 'MONTH', documentId: '2026-11', documentNumber: null }, NAMES)).toBe('Noviembre de 2026')
  expect(recordName({ documentType: 'MONEY_ACCOUNT', documentId: 'a1', documentNumber: null }, NAMES)).toBe('Caja chica')
})
