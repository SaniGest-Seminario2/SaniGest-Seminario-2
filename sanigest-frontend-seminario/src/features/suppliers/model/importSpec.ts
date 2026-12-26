import { optionsOf, type ImportColumn } from '@/features/data-import/model/columns'
import type { ImportSpec } from '@/features/data-import/model/importer'
import { issuesByField } from '@/features/data-import/model/issues'
import { restoreZeros } from '@/features/data-import/model/values'
import { toCreateSupplierRequest } from './mappers'
import { SUPPLIER_FORM_DEFAULTS, supplierSchema, type SupplierFormInput } from './schemas'
import {
  CREDIT_TERM_DAYS, creditTermLabel, SUPPLIER_CATEGORY_LABELS, SUPPLIER_PAYMENT_TERM_LABELS, SUPPLIER_STATUS_LABELS, SUPPLY_TYPE_LABELS,
  type CreateSupplierRequest,
} from './types'

type Field = keyof SupplierFormInput

export const ONLY_CREDIT = 'No aplica cuando la condición de pago es de contado'

export const SUPPLIER_COLUMNS: readonly ImportColumn<Field>[] = [
  {
    field: 'name', header: 'Nombre o razón social', required: true, width: 34, example: 'Suministros del Cibao SRL',
    aliases: ['Nombre', 'Nombre comercial', 'Razón social', 'Proveedor', 'Suplidor'], help: 'Hasta 200 caracteres.',
  },
  {
    field: 'taxId', header: 'RNC o cédula', required: true, width: 18, text: true, example: '401-00755-1',
    aliases: ['RNC', 'Cédula', 'Cédula o RNC', 'RNC/Cédula', 'Cédula/RNC', 'Documento'],
    help: 'Con o sin guiones. Un proveedor se reconoce por su documento.',
  },
  { field: 'contactName', header: 'Persona de contacto', width: 24, example: 'Laura Méndez', aliases: ['Contacto'], help: 'Hasta 150 caracteres.' },
  {
    field: 'phone', header: 'Teléfono', width: 18, text: true, example: '809-555-1234', aliases: ['Celular'],
    help: 'Diez dígitos con 809, 829 u 849; de otro país, con + y su código.',
  },
  {
    field: 'email', header: 'Correo electrónico', width: 28, text: true, example: 'ventas@delcibao.do', aliases: ['Correo', 'Email', 'E-mail'],
    help: 'Con crédito es obligatorio un teléfono o un correo.',
  },
  { field: 'address', header: 'Dirección', width: 34, example: 'Av. 27 de Febrero 100', help: 'Hasta 300 caracteres.' },
  {
    field: 'supplyType', header: 'Tipo de suministro', width: 22, example: 'Productos', aliases: ['Suministro'],
    options: optionsOf(SUPPLY_TYPE_LABELS, { BOTH: ['Ambos'], PRODUCTS: ['Producto', 'Bienes'], SERVICES: ['Servicio'] }),
    help: 'Vacía: productos y servicios.',
  },
  { field: 'category', header: 'Categoría', width: 26, example: 'Materiales y suministros', options: optionsOf(SUPPLIER_CATEGORY_LABELS), help: 'Vacía: otros.' },
  {
    field: 'paymentTerm', header: 'Condición de pago', width: 18, example: 'Crédito', aliases: ['Condición'],
    options: optionsOf(SUPPLIER_PAYMENT_TERM_LABELS, { CASH: ['Al contado', 'Efectivo'], CREDIT: ['A crédito'] }), help: 'Vacía: contado.',
  },
  {
    field: 'creditTermDays', header: 'Plazo de crédito', width: 16, example: '30 días', aliases: ['Plazo', 'Días de crédito'],
    options: CREDIT_TERM_DAYS.map((days) => ({ value: String(days), label: creditTermLabel(days), aliases: [String(days)] })),
    help: 'Obligatoria con crédito o ambas; con contado, vacía.',
  },
  { field: 'status', header: 'Estado', width: 12, example: 'Activo', options: optionsOf(SUPPLIER_STATUS_LABELS), help: 'Vacía: activo.' },
  { field: 'notes', header: 'Observaciones', width: 34, example: 'Entrega los martes', aliases: ['Notas', 'Comentarios'], help: 'Hasta 1000 caracteres.' },
]

export const supplierImport: ImportSpec<Field, CreateSupplierRequest> = {
  columns: SUPPLIER_COLUMNS,
  parse: (values) => {
    const filled = Object.fromEntries(Object.entries(values).filter(([, value]) => value !== '')) as Partial<SupplierFormInput>
    const parsed = supplierSchema.safeParse({ ...SUPPLIER_FORM_DEFAULTS, category: 'OTHER', ...filled, taxId: restoreZeros(values.taxId) })
    if (!parsed.success) return { errors: issuesByField(parsed.error) }
    // El formulario deshabilita el plazo con Contado; aquí el archivo se contradice y no se adivina cuál vale.
    if (parsed.data.paymentTerm === 'CASH' && parsed.data.creditTermDays !== '') return { errors: { creditTermDays: ONLY_CREDIT } }
    return { request: toCreateSupplierRequest(parsed.data) }
  },
  identity: ({ taxId }) => ({ key: `taxId:${taxId}`, field: 'taxId' }),
}
