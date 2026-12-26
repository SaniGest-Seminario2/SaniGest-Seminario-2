import { optionsOf, type ImportColumn } from '@/features/data-import/model/columns'
import type { ImportSpec } from '@/features/data-import/model/importer'
import { issuesByField } from '@/features/data-import/model/issues'
import { normalizeMoney } from '@/shared/lib/money'
import { toCreateProductRequest } from './mappers'
import { PRODUCT_FORM_DEFAULTS, productSchema, type ProductFormInput } from './schemas'
import {
  EXEMPT, PRODUCT_CATEGORY_LABELS, PRODUCT_STATUS_LABELS, PRODUCT_TYPE_LABELS, PRODUCT_UNIT_LABELS, unitsOf,
  type CreateProductRequest, type ProductType,
} from './types'

type Field = 'name' | 'sku' | 'type' | 'category' | 'barcode' | 'unit' | 'description' | 'cost' | 'price' | 'taxRate'
  | 'initialStock' | 'minStock' | 'maxStock' | 'location' | 'status'

export const ONLY_PRODUCT = 'Solo aplica a productos'
export const AMBIGUOUS_AMOUNT = 'Usa el punto para los decimales, como 1250.50'

export const PRODUCT_COLUMNS: readonly ImportColumn<Field>[] = [
  {
    field: 'name', header: 'Nombre', required: true, width: 34, example: 'Cartucho de tinta', aliases: ['Artículo', 'Producto', 'Nombre del artículo'],
    help: 'Hasta 200 caracteres.',
  },
  {
    field: 'sku', header: 'Código (SKU)', width: 16, text: true, example: 'TIN-001', aliases: ['SKU', 'Referencia', 'Código interno'],
    help: 'Sin espacios y único. Vacía: lo generamos. Sin código, un artículo se reconoce por su nombre.',
  },
  { field: 'type', header: 'Tipo', width: 12, example: 'Producto', aliases: ['Tipo de artículo'], options: optionsOf(PRODUCT_TYPE_LABELS), help: 'Vacía: producto.' },
  {
    field: 'category', header: 'Categoría', width: 24, example: 'Tecnología', options: optionsOf(PRODUCT_CATEGORY_LABELS, { OTHER: ['Otro', 'Otra', 'Otras'] }),
    help: 'Vacía: Otros. Consultoría, Mantenimiento y Servicios profesionales son de servicios; las demás, de productos.',
  },
  { field: 'price', header: 'Precio sin ITBIS', required: true, width: 16, example: '1250.00', aliases: ['Precio', 'Precio de venta'], help: 'Mayor que 0, con punto para los decimales. No incluyas el ITBIS.' },
  { field: 'cost', header: 'Costo sin ITBIS', width: 16, example: '850.00', aliases: ['Costo', 'Precio de compra'], help: 'Vacía: 0.' },
  {
    field: 'taxRate', header: 'ITBIS', width: 18, example: '18%', aliases: ['Impuesto', 'Tasa', 'Tasa de ITBIS'],
    options: [
      { value: '18.00', label: '18%', aliases: ['18', '0.18', 'Gravado'] },
      { value: '16.00', label: '16%', aliases: ['16', '0.16'] },
      { value: '0.00', label: '0% (exportación)', aliases: ['0'] },
      { value: EXEMPT, label: 'Exento', aliases: ['E'] },
    ],
    help: 'Vacía: 18%. Usa Exento para lo que no lleva ITBIS; 0% es solo para exportaciones.',
  },
  {
    field: 'unit', header: 'Unidad', width: 14, example: 'Caja', aliases: ['Unidad de medida', 'Medida'],
    options: optionsOf(PRODUCT_UNIT_LABELS, {
      UNIT: ['Unidades', 'Und', 'Ud', 'U'], BOX: ['Cajas'], PACKAGE: ['Paquetes', 'Paq'], POUND: ['Libras', 'Lb', 'Lbs'],
      KILOGRAM: ['Kilogramos', 'Kilo', 'Kilos', 'Kg'], LITER: ['Litros', 'Lt', 'L'], METER: ['Metros', 'M'], HOUR: ['Horas'],
    }),
    help: 'Vacía: Unidad en productos y Servicio en servicios. Servicio, Hora, Día, Mes y Proyecto son de servicios.',
  },
  {
    field: 'initialStock', header: 'Existencia inicial', width: 16, example: '24', aliases: ['Existencia', 'Existencias', 'Stock', 'Cantidad', 'Inventario'],
    help: 'Solo productos. Pon 0 si está agotado. Si dejas vacías todas las columnas de existencias, no se controla el inventario del artículo.',
  },
  { field: 'minStock', header: 'Stock mínimo', width: 14, example: '5', aliases: ['Mínimo', 'Existencia mínima'], help: 'Avisa cuando queda menos. Vacía: 0.' },
  { field: 'maxStock', header: 'Stock máximo', width: 14, example: '100', aliases: ['Máximo', 'Existencia máxima'], help: 'Igual o mayor que el mínimo.' },
  { field: 'location', header: 'Ubicación', width: 18, example: 'Pasillo 2', help: 'Dónde se guarda. Hasta 150 caracteres.' },
  { field: 'barcode', header: 'Código de barras', width: 18, text: true, example: '7460000001234', help: 'Solo productos.' },
  { field: 'description', header: 'Descripción', width: 34, example: 'Negro, para impresora láser', help: 'Hasta 1000 caracteres.' },
  { field: 'status', header: 'Estado', width: 12, example: 'Activo', options: optionsOf(PRODUCT_STATUS_LABELS), help: 'Vacía: activo.' },
]

const STOCK_FIELDS = ['initialStock', 'minStock', 'maxStock', 'location'] as const
const AMOUNT_FIELDS = ['price', 'cost'] as const
const QUANTITY_FIELDS = ['initialStock', 'minStock', 'maxStock'] as const
/** `1.250,50` o `850,5`: al quitar la coma como separador de miles saldría otro importe. */
const DECIMAL_COMMA = /,\d{1,2}$|\..*,/

/** `quantityDecimals`: los que admite la configuración de la empresa. */
export const productImport = (quantityDecimals: number): ImportSpec<Field, CreateProductRequest> => ({
  columns: PRODUCT_COLUMNS,
  parse: (values) => {
    const type = (values.type || 'PRODUCT') as ProductType
    const errors: Partial<Record<Field, string>> = {}
    for (const field of [...AMOUNT_FIELDS, ...QUANTITY_FIELDS]) if (DECIMAL_COMMA.test(values[field])) errors[field] = AMBIGUOUS_AMOUNT
    if (type === 'SERVICE') for (const field of [...STOCK_FIELDS, 'barcode'] as const) if (values[field]) errors[field] = ONLY_PRODUCT
    const amount = (text: string) => (text === '' ? '' : normalizeMoney(text) ?? text)
    const trackInventory = type === 'PRODUCT' && STOCK_FIELDS.some((field) => values[field] !== '')
    const parsed = productSchema(quantityDecimals).safeParse({
      ...PRODUCT_FORM_DEFAULTS, ...values, type, trackInventory,
      category: values.category || 'OTHER',
      unit: values.unit || unitsOf(type)[0],
      price: amount(values.price),
      cost: amount(values.cost) || '0.00',
      taxRate: values.taxRate || '18.00',
      initialStock: values.initialStock || '0',
      minStock: values.minStock || '0',
      status: values.status || 'ACTIVE',
    } as ProductFormInput)
    if (parsed.success && Object.keys(errors).length === 0) return { request: toCreateProductRequest(parsed.data) }
    return { errors: { ...(parsed.error ? issuesByField<Field>(parsed.error) : {}), ...errors } }
  },
  identity: ({ sku, name }) => (sku
    ? { key: `sku:${sku.toLowerCase()}`, field: 'sku' }
    : { key: `name:${name.toLowerCase()}`, field: 'name' }),
  // Un código generado no puede ocupar el que trae otra fila del archivo.
  first: ({ sku }) => sku !== undefined,
})
