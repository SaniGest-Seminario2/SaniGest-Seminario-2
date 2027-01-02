import { columnTexts, type ImportColumn } from '@/services/data-import/importColumns'
import type { ImportSpec } from '@/services/data-import/importFile'
import { OPENING_COLUMNS, openingKey, partyOf, readOpening } from '@/services/shared-ledger/openingBalance'
import { translator } from '@/shared/i18n'
import type { OpeningReceivable } from '@/types/receivables'

const text = translator('imports')

type Field = 'customerTaxId' | 'customerName' | 'number' | 'issueDate' | 'dueDate' | 'balance' | 'itbis'
export const CUSTOMER_REQUIRED = text('customerRequired')

export const RECEIVABLE_COLUMNS: readonly ImportColumn<Field>[] = [
  { field: 'customerTaxId', ...columnTexts('openingCustomerTaxId'), width: 24, text: true, example: '401-00755-1' },
  { field: 'customerName', ...columnTexts('openingCustomer'), width: 34, example: text('example_customer') },
  ...OPENING_COLUMNS.map((importColumn) => ({ ...importColumn, field: importColumn.field === 'date' ? 'issueDate' as const : importColumn.field })),
]

export const receivableImport: ImportSpec<Field, OpeningReceivable> = {
  columns: RECEIVABLE_COLUMNS,
  parse: ({ customerTaxId, customerName, issueDate, ...rest }) => {
    const party = partyOf(customerTaxId, customerName)
    const read = readOpening({ ...rest, date: issueDate })
    const missing = party.taxId || party.name ? {} : { customerName: CUSTOMER_REQUIRED }
    if ('errors' in read || missing.customerName) {
      const { date, ...errors } = 'errors' in read ? read.errors : {}
      return { errors: { ...missing, ...errors, ...(date && { issueDate: date }) } }
    }
    const { date, ...values } = read.values
    return { request: { customerTaxId: party.taxId, customerName: party.name, issueDate: date, ...values } }
  },
  identity: ({ customerTaxId, customerName, number }) => ({ key: openingKey(customerTaxId, customerName, number), field: 'number' }),
}
