import { optionsOf, type ImportColumn } from '@/features/data-import/model/columns'
import type { ImportSpec } from '@/features/data-import/model/importer'
import { issuesByField } from '@/features/data-import/model/issues'
import { isValidCedula, isValidRnc, normalizeTaxId } from '@/shared/lib/dominicanTaxId'
import { toCreateCustomerRequest } from './mappers'
import { CUSTOMER_FORM_DEFAULTS, customerSchema, type CustomerFormInput } from './schemas'
import {
  CATEGORY_LABELS, CUSTOMER_STATUS_LABELS, CUSTOMER_TYPE_LABELS, FISCAL_RECEIPT_LABELS, PAYMENT_TERM_LABELS,
  type CreateCustomerRequest,
} from './types'

type Field = keyof CustomerFormInput

export const CUSTOMER_COLUMNS: readonly ImportColumn<Field>[] = [
  {
    field: 'fullName', header: 'Nombre o razón social', required: true, width: 34, example: 'Distribuidora La Económica SRL',
    aliases: ['Nombre', 'Nombre completo', 'Razón social', 'Cliente'], help: 'Hasta 200 caracteres.',
  },
  {
    field: 'customerType', header: 'Tipo de cliente', width: 18, example: 'Persona jurídica', aliases: ['Tipo'],
    options: optionsOf(CUSTOMER_TYPE_LABELS, { INDIVIDUAL: ['Física', 'Persona'], LEGAL_ENTITY: ['Jurídica', 'Empresa'] }),
    help: 'Si la dejas vacía: jurídica con un RNC, física con una cédula o sin documento.',
  },
  {
    field: 'taxId', header: 'Cédula o RNC', width: 18, text: true, example: '401-00755-1',
    aliases: ['Cédula', 'RNC', 'RNC o cédula', 'Cédula/RNC', 'RNC/Cédula', 'Documento'],
    help: 'Con o sin guiones. Sin documento, un cliente se reconoce por su nombre.',
  },
  {
    field: 'primaryPhone', header: 'Teléfono principal', width: 18, text: true, example: '809-555-1234', aliases: ['Teléfono', 'Celular'],
    help: 'Diez dígitos con 809, 829 u 849; de otro país, con + y su código.',
  },
  {
    field: 'email', header: 'Correo electrónico', width: 28, text: true, example: 'compras@laeconomica.do', aliases: ['Correo', 'Email', 'E-mail'],
    help: 'Con crédito es obligatorio un teléfono o un correo.',
  },
  { field: 'secondaryPhone', header: 'Teléfono alternativo', width: 18, text: true, example: '829-555-0000', aliases: ['Teléfono 2'], help: 'Igual que el principal.' },
  { field: 'address', header: 'Dirección', width: 34, example: 'Av. 27 de Febrero 100', help: 'Hasta 300 caracteres.' },
  { field: 'province', header: 'Provincia', width: 18, example: 'Santiago', help: 'Hasta 100 caracteres.' },
  { field: 'municipality', header: 'Municipio', width: 18, example: 'Santiago de los Caballeros', aliases: ['Ciudad'], help: 'Hasta 100 caracteres.' },
  { field: 'country', header: 'País', width: 20, example: 'República Dominicana', help: 'Vacía: República Dominicana.' },
  {
    field: 'fiscalReceiptType', header: 'Comprobante habitual', width: 22, example: 'Crédito fiscal', aliases: ['Comprobante', 'NCF', 'Tipo de comprobante'],
    options: optionsOf(FISCAL_RECEIPT_LABELS, {
      FINAL_CONSUMER: ['B02', 'E32', 'Consumo'], TAX_CREDIT: ['B01', 'E31'], SPECIAL_REGIME: ['B14', 'E44'], GOVERNMENTAL: ['B15', 'E45'],
    }),
    help: 'Vacía: consumidor final. Las demás exigen cédula o RNC.',
  },
  {
    field: 'paymentTerm', header: 'Condición de pago', width: 18, example: 'Crédito', aliases: ['Condición'],
    options: optionsOf(PAYMENT_TERM_LABELS, { CASH: ['Al contado', 'Efectivo'], CREDIT: ['A crédito'] }), help: 'Vacía: contado.',
  },
  { field: 'category', header: 'Categoría', width: 16, example: 'Mayorista', options: optionsOf(CATEGORY_LABELS), help: 'Vacía: regular.' },
  { field: 'status', header: 'Estado', width: 12, example: 'Activo', options: optionsOf(CUSTOMER_STATUS_LABELS), help: 'Vacía: activo.' },
  { field: 'notes', header: 'Observaciones', width: 34, example: 'Entrega los martes', aliases: ['Notas', 'Comentarios'], help: 'Hasta 1000 caracteres.' },
]

/** Excel guarda como número una cédula sin guiones y pierde los ceros del principio. */
function restoreZeros(value: string): string {
  const digits = normalizeTaxId(value) ?? ''
  const cedula = digits.padStart(11, '0')
  return /^\d{8,10}$/.test(digits) && !isValidRnc(digits) && isValidCedula(cedula) ? cedula : value
}

export const customerImport: ImportSpec<Field, CreateCustomerRequest> = {
  columns: CUSTOMER_COLUMNS,
  parse: (values) => {
    const filled = Object.fromEntries(Object.entries(values).filter(([, value]) => value !== '')) as Partial<CustomerFormInput>
    const taxId = restoreZeros(values.taxId)
    const parsed = customerSchema.safeParse({
      ...CUSTOMER_FORM_DEFAULTS, customerType: isValidRnc(taxId) ? 'LEGAL_ENTITY' : 'INDIVIDUAL', ...filled, taxId,
    })
    return parsed.success ? { request: toCreateCustomerRequest(parsed.data) } : { errors: issuesByField(parsed.error) }
  },
  identity: ({ taxId, fullName }) => (taxId
    ? { key: `taxId:${taxId}`, field: 'taxId' }
    : { key: `name:${fullName.toLowerCase()}`, field: 'fullName' }),
}
