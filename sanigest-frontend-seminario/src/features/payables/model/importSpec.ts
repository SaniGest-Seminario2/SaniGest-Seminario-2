import { optionsOf, type ImportColumn } from '@/features/data-import/model/columns'
import type { ImportSpec } from '@/features/data-import/model/importer'
import { PURCHASE_TYPE_LABELS, type PurchaseType } from '@/features/purchases/model/types'
import { OPENING_COLUMNS, openingKey, partyOf, readOpening } from '@/features/shared-ledger/model/openingBalance'
import type { OpeningPayable } from './types'

type Field = 'supplierTaxId' | 'supplierName' | 'type' | 'number' | 'documentDate' | 'dueDate' | 'balance' | 'itbis'
export const SUPPLIER_REQUIRED = 'Indica el proveedor o su cédula o RNC'

export const PAYABLE_COLUMNS: readonly ImportColumn<Field>[] = [
  {
    field: 'supplierTaxId', header: 'Cédula o RNC del proveedor', width: 26, text: true, example: '401-00755-1',
    aliases: ['Cédula o RNC', 'Cédula', 'RNC', 'RNC o cédula', 'Cédula/RNC', 'RNC/Cédula'],
    help: 'La forma más segura de reconocer al proveedor. Si la dejas vacía, se busca por su nombre.',
  },
  {
    field: 'supplierName', header: 'Proveedor', width: 34, example: 'Suministros del Cibao SRL',
    aliases: ['Nombre', 'Nombre del proveedor', 'Suplidor', 'Nombre o razón social', 'Razón social'],
    help: 'Igual que en tu listado de proveedores, donde debe estar registrado. Obligatorio si no indicas el documento.',
  },
  {
    field: 'type', header: 'Tipo', width: 12, example: 'Gasto', options: optionsOf(PURCHASE_TYPE_LABELS, { EXPENSE: ['Servicio', 'Servicios', 'Gastos'], PURCHASE: ['Compras'], ASSET: ['Activos', 'Activo fijo'] }),
    help: 'Vacía: compra. Usa Gasto para servicios como alquileres u honorarios: solo a los gastos se les retiene ISR al pagar.',
  },
  ...OPENING_COLUMNS.map((c) => ({ ...c, field: c.field === 'date' ? 'documentDate' as const : c.field })),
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
