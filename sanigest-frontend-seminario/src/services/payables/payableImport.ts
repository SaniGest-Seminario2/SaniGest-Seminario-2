import { columnTexts, optionNames, optionsOf, type ImportColumn } from '@/services/data-import/importColumns'
import type { ImportSpec } from '@/services/data-import/importFile'
import { PURCHASE_TYPE_LABELS } from '@/types/purchases'
import type { PurchaseType } from '@/types/documents'
import { OPENING_COLUMNS, openingKey, partyOf, readOpening } from '@/services/shared-ledger/openingBalance'
import { translator } from '@/shared/i18n'
import type { OpeningPayable } from '@/types/payables'

const text = translator('imports')

type Field = 'supplierTaxId' | 'supplierName' | 'type' | 'number' | 'documentDate' | 'dueDate' | 'balance' | 'itbis'
export const SUPPLIER_REQUIRED = text('supplierRequired')

export const PAYABLE_COLUMNS: readonly ImportColumn<Field>[] = [
  { field: 'supplierTaxId', ...columnTexts('openingSupplierTaxId'), width: 26, text: true, example: '401-00755-1' },
  { field: 'supplierName', ...columnTexts('openingSupplier'), width: 34, example: text('example_supplier') },
  {
    field: 'type', ...columnTexts('payableType'), width: 12, example: PURCHASE_TYPE_LABELS.EXPENSE,
    options: optionsOf(PURCHASE_TYPE_LABELS, optionNames('purchases', 'type')),
  },
  ...OPENING_COLUMNS.map((importColumn) => ({ ...importColumn, field: importColumn.field === 'date' ? 'documentDate' as const : importColumn.field })),
]

export const payableImport: ImportSpec<Field, OpeningPayable> = {
  columns: PAYABLE_COLUMNS,
  parse: ({ supplierTaxId, supplierName, type, documentDate, ...rest }) => {
    const party = partyOf(supplierTaxId, supplierName)
    const read = readOpening({ ...rest, date: documentDate })
    const missing = party.taxId || party.name ? {} : { supplierName: SUPPLIER_REQUIRED }
    if ('errors' in read || missing.supplierName) {
      const { date, ...errors } = 'errors' in read ? read.errors : {}
      return { errors: { ...missing, ...errors, ...(date && { documentDate: date }) } }
    }
    const { date, ...values } = read.values
    return { request: { supplierTaxId: party.taxId, supplierName: party.name, type: (type || 'PURCHASE') as PurchaseType, documentDate: date, ...values } }
  },
  identity: ({ supplierTaxId, supplierName, number }) => ({ key: openingKey(supplierTaxId, supplierName, number), field: 'number' }),
}
