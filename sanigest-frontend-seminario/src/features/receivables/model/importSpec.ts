import type { ImportColumn } from '@/features/data-import/model/columns'
import type { ImportSpec } from '@/features/data-import/model/importer'
import { OPENING_COLUMNS, openingKey, partyOf, readOpening } from '@/features/shared-ledger/model/openingBalance'
import type { OpeningReceivable } from './types'

type Field = 'customerTaxId' | 'customerName' | 'number' | 'issueDate' | 'dueDate' | 'balance' | 'itbis'
export const CUSTOMER_REQUIRED = 'Indica el cliente o su cédula o RNC'

export const RECEIVABLE_COLUMNS: readonly ImportColumn<Field>[] = [
  {
    field: 'customerTaxId', header: 'Cédula o RNC del cliente', width: 24, text: true, example: '401-00755-1',
    aliases: ['Cédula o RNC', 'Cédula', 'RNC', 'RNC o cédula', 'Cédula/RNC', 'RNC/Cédula'],
    help: 'La forma más segura de reconocer al cliente. Si la dejas vacía, se busca por su nombre.',
  },
  {
    field: 'customerName', header: 'Cliente', width: 34, example: 'Distribuidora La Económica SRL',
    aliases: ['Nombre', 'Nombre del cliente', 'Nombre o razón social', 'Razón social'],
    help: 'Igual que en tu listado de clientes, donde debe estar registrado. Obligatorio si no indicas el documento.',
  },
  ...OPENING_COLUMNS.map((c) => ({ ...c, field: c.field === 'date' ? 'issueDate' as const : c.field })),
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
