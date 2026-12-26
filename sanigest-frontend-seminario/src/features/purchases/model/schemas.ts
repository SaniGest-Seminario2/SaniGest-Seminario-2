import type { Path } from 'react-hook-form'
import { z } from 'zod'
import {
  CASH_PAYMENT_FIELDS, cashPaymentIssues, cashPaymentShape, cashPaymentValues, type CashPaymentValues,
} from '@/features/shared-ledger/model/cashPayment'
import {
  withholdingDefaults, WITHHOLDING_FIELDS, withholdingIssues, withholdingShape, type Bases, type WithholdingValues,
} from '@/features/shared-ledger/model/withholding'
import { maxLengthMessage, optionalText, REQUIRED } from '@/shared/forms/fieldSchemas'
import { isIsoDate } from '@/shared/hooks/useListQueryParams'
import { toCents } from '@/shared/lib/decimal'
import {
  AMOUNT_POSITIVE, DATE_IN_FUTURE, DATE_MESSAGE, decimalsMessage, isPercent, MONEY_MESSAGE, moneyField, PERCENT_MESSAGE, percentField, QUANTITY_MESSAGE, quantityField,
} from '@/shared/forms/decimalFields'
import {
  ASSET_CATEGORIES, COST_TYPES, EXPENSE_CATEGORIES, PAYMENT_CONDITIONS, RECEIPT_TYPES, REGISTRABLE_RECEPTIONS,
  type AssetCategory, type CostType, type ExpenseCategory, type PaymentCondition, type PurchaseType, type ReceiptType, type RegistrableReception,
} from './types'
import { defaultCostType, defaultNature, NATURES, type Nature } from './costType'
import { itbisExceeded, OVER_ITBIS, taxesFormValues, taxesOf, taxesShape, type TaxesFormValues } from './taxes'
import { calculateExpense, calculateLine, netAmount, sumAmounts, type LineValues } from './totals'

export const MAX_LINES = 200
export const INVOICE_MAX = 50
export const NOTES_MAX = 1000
export const WAREHOUSE_MAX = 100
export const DESCRIPTION_MAX = 200
export const CONCEPT_MAX = 200

export { DATE_MESSAGE, decimalsMessage, isPercent, MONEY_MESSAGE, PERCENT_MESSAGE, QUANTITY_MESSAGE }
export const DUE_DATE_REQUIRED = 'Es obligatorio con pago a crédito'
export const DUE_BEFORE_DOCUMENT = 'Debe ser igual o posterior a la fecha del documento'
export const NCF_MESSAGE = 'Debe ser un NCF (B + 2 dígitos + 8 dígitos) o un e-NCF (E + 2 dígitos + 10 dígitos)'
export const NCF_REQUIRED = 'Es obligatorio con este tipo de comprobante'
export const RECEPTION_INVALID = 'Regístrala pendiente y anota lo recibido en Recepciones'
export const LINES_MIN = 'Agrega al menos un artículo'
export const LINES_MAX = `Como máximo ${MAX_LINES} artículos`
export const ITBIS_MESSAGE = 'Debe estar entre 0 y 18, con hasta 2 decimales'
export const SERVICES_OVER_NET = 'No puede superar el importe sin ITBIS'
export const PRODUCT_REQUIRED = 'Selecciona un producto'

/** NCF tradicional (`B01` + 8) o electrónico (`E31` + 10). */
export const NCF_PATTERN = /^(?:B\d{2}\d{8}|E\d{2}\d{10})$/
const money = moneyField()
const percent = percentField()
/** Ninguna factura cobra más que la tasa general; menos sí, si el ITBIS va sobre una parte del importe. */
const itbis = percent.refine((v) => !isPercent(v) || toCents(v) <= 1_800n, ITBIS_MESSAGE)
const quantity = quantityField
const lineAmounts = (decimals: number) => ({
  quantity: quantity(decimals), unitCost: money, discountPercent: percent, itbisRate: itbis,
})
const lines = <T extends z.ZodType>(line: T) => z.array(line, { error: LINES_MIN }).min(1, LINES_MIN).max(MAX_LINES, LINES_MAX)

const common = {
  supplierId: z.string().min(1, REQUIRED),
  documentDate: z.string().refine(isIsoDate, DATE_MESSAGE),
  supplierInvoiceNumber: optionalText(INVOICE_MAX),
  receiptType: z.enum(RECEIPT_TYPES, { error: REQUIRED }),
  ncf: z.string().trim().toUpperCase(),
  paymentCondition: z.enum(PAYMENT_CONDITIONS, { error: REQUIRED }),
  dueDate: z.string().trim(),
  ...cashPaymentShape,
  ...withholdingShape,
  notes: optionalText(NOTES_MAX),
  costType: z.enum(COST_TYPES, { error: REQUIRED }),
  taxes: taxesShape,
}
/** Solo en gastos y activos: una compra es de productos, siempre bienes. */
const nature = { nature: z.enum(NATURES, { error: REQUIRED }), servicesAmount: money }

/**
 * Reglas del contrato, compartidas por el formulario y el mock. Una variante por tipo (`discriminatedUnion`): el
 * resultado solo trae los campos del tipo elegido, así lo que se escribió en otro tipo nunca se envía.
 * `quantityDecimals` viene de la configuración de la empresa. Registrar exige además {@link registrationIssues}.
 */
export const purchaseSchema = (quantityDecimals: number) => z.discriminatedUnion('type', [
  z.object({
    ...common,
    type: z.literal('PURCHASE'),
    lines: lines(z.object({ productId: z.string().min(1, PRODUCT_REQUIRED), ...lineAmounts(quantityDecimals) })),
    receptionStatus: z.enum(REGISTRABLE_RECEPTIONS, { error: RECEPTION_INVALID }),
    warehouse: optionalText(WAREHOUSE_MAX),
  }),
  z.object({
    ...common,
    type: z.literal('ASSET'),
    lines: lines(z.object({
      description: z.string().trim().min(1, REQUIRED).max(DESCRIPTION_MAX, maxLengthMessage(DESCRIPTION_MAX)),
      ...lineAmounts(quantityDecimals),
    })),
    assetCategory: z.enum(ASSET_CATEGORIES, { error: REQUIRED }),
    ...nature,
  }),
  z.object({
    ...common,
    type: z.literal('EXPENSE'),
    expense: z.object({
      category: z.enum(EXPENSE_CATEGORIES, { error: REQUIRED }),
      concept: z.string().trim().min(1, REQUIRED).max(CONCEPT_MAX, maxLengthMessage(CONCEPT_MAX)),
      amount: money,
      itbisRate: itbis,
    }),
    ...nature,
  }),
], { error: 'Tipo de operación no válido' }).superRefine((v, ctx) => {
  const fail = (path: string, message: string) => ctx.addIssue({ code: 'custom', path: [path], message })
  if (v.paymentCondition === 'CREDIT') {
    if (v.dueDate === '') fail('dueDate', DUE_DATE_REQUIRED)
    else if (!isIsoDate(v.dueDate)) fail('dueDate', DATE_MESSAGE)
    else if (isIsoDate(v.documentDate) && v.dueDate < v.documentDate) fail('dueDate', DUE_BEFORE_DOCUMENT)
  }
  if (v.type !== 'PURCHASE' && v.nature === 'BOTH' && toCents(v.servicesAmount) > toCents(netAmount(v))) fail('servicesAmount', SERVICES_OVER_NET)
  const itbis = itbisOf(v)
  if (itbisExceeded(taxesOf(v.taxes, itbis), itbis)) {
    ctx.addIssue({ code: 'custom', path: ['taxes', toCents(v.taxes.itbisToCost) > 0n ? 'itbisToCost' : 'itbisProportional'], message: OVER_ITBIS })
  }
  if (v.receiptType !== 'OTRO' && v.ncf !== '' && !NCF_PATTERN.test(v.ncf)) fail('ncf', NCF_MESSAGE)
})

export type PurchaseFormOutput = z.output<ReturnType<typeof purchaseSchema>>

type ItbisSource = { type: 'EXPENSE'; expense: { amount: string; itbisRate: string } } | { type: 'PURCHASE' | 'ASSET'; lines: LineValues[] }
/** ITBIS facturado. */
export const itbisOf = (v: ItbisSource) => (v.type === 'EXPENSE' ? calculateExpense(v.expense) : sumAmounts(v.lines.map(calculateLine))).itbis

type WithAmounts = Pick<PurchaseFormValues, 'type' | 'nature' | 'servicesAmount' | 'lines' | 'expense'>

/** Lo que se puede retener al pagar de contado: ISR sobre los servicios (una compra es de bienes) e ITBIS sobre el facturado. */
export function withholdableOf({ type, nature, servicesAmount, lines, expense }: WithAmounts): Bases {
  const { itbis } = type === 'EXPENSE' ? calculateExpense(expense) : sumAmounts(lines.map(calculateLine))
  if (type === 'PURCHASE' || nature === 'GOODS') return { isr: '0.00', itbis }
  return { isr: nature === 'BOTH' ? servicesAmount : netAmount(type === 'EXPENSE' ? { type, expense } : { type, lines }), itbis }
}

/**
 * Lo que un borrador puede dejar pendiente y un registro no (`PurchasePolicy` y `PurchaseFacade`): el NCF, los costos, el
 * medio de pago y la cuenta si es de contado, y una fecha que no sea futura. `today`, en `AAAA-MM-DD`.
 */
export function registrationIssues(values: PurchaseFormOutput, today: string): { path: Path<PurchaseFormValues>; message: string }[] {
  const issues: { path: Path<PurchaseFormValues>; message: string }[] = []
  if (values.documentDate > today) issues.push({ path: 'documentDate', message: DATE_IN_FUTURE })
  if (values.receiptType !== 'OTRO' && values.ncf === '') issues.push({ path: 'ncf', message: NCF_REQUIRED })
  issues.push(...cashPaymentIssues(values))
  if (values.paymentCondition === 'CASH') issues.push(...withholdingIssues(values, withholdableOf(values as unknown as WithAmounts)))
  if (values.type !== 'PURCHASE' && values.nature === 'BOTH' && toCents(values.servicesAmount) === 0n) {
    issues.push({ path: 'servicesAmount', message: AMOUNT_POSITIVE })
  }
  if (values.type === 'EXPENSE') {
    if (toCents(values.expense.amount) === 0n) issues.push({ path: 'expense.amount', message: AMOUNT_POSITIVE })
  } else {
    values.lines.forEach((line, i) => {
      if (toCents(line.unitCost) === 0n) issues.push({ path: `lines.${i}.unitCost`, message: AMOUNT_POSITIVE })
    })
  }
  return issues
}

/** Una línea del formulario: tiene los campos de compra y de activo, el esquema se queda con los del tipo. */
export type LineFormValues = {
  productId: string
  description: string
  quantity: string
  unitCost: string
  discountPercent: string
  itbisRate: string
}

/**
 * Valores del formulario: todos los campos de los tres tipos, para que react-hook-form los registre sin cambiar de
 * forma. Al cambiar de tipo se reinician los del tipo anterior (`typeChanges`).
 */
export type PurchaseFormValues = CashPaymentValues & WithholdingValues & {
  type: PurchaseType
  supplierId: string
  documentDate: string
  supplierInvoiceNumber: string
  receiptType: ReceiptType
  ncf: string
  paymentCondition: PaymentCondition
  dueDate: string
  notes: string
  lines: LineFormValues[]
  receptionStatus: RegistrableReception
  warehouse: string
  assetCategory: AssetCategory
  expense: { category: ExpenseCategory; concept: string; amount: string; itbisRate: string }
  costType: CostType
  nature: Nature
  /** Solo cuenta con `nature: BOTH`. */
  servicesAmount: string
  taxes: TaxesFormValues
}

export const emptyLine = (itbisRate: string): LineFormValues => ({
  productId: '', description: '', quantity: '1', unitCost: '0.00', discountPercent: '0', itbisRate,
})

export const TYPE_FIELDS = ['lines', 'receptionStatus', 'warehouse', 'assetCategory', 'expense', 'costType', 'nature', 'servicesAmount'] as const

/** Lo propio de cada tipo, vacío: lo que queda al elegir otro tipo. */
export function typeDefaults(itbisRate: string, type: PurchaseType): Pick<PurchaseFormValues, (typeof TYPE_FIELDS)[number]> {
  return {
    lines: [emptyLine(itbisRate)],
    receptionStatus: 'PENDING',
    warehouse: '',
    assetCategory: 'IT_EQUIPMENT',
    expense: { category: 'ELECTRICITY', concept: '', amount: '0.00', itbisRate },
    costType: defaultCostType(type, 'ELECTRICITY'),
    nature: defaultNature(type),
    servicesAmount: '0.00',
  }
}

export function purchaseFormDefaults(
  { documentDate, itbisRate, type = 'PURCHASE' }: { documentDate: string; itbisRate: string; type?: PurchaseType },
): PurchaseFormValues {
  return {
    type, supplierId: '', documentDate, supplierInvoiceNumber: '', receiptType: 'CREDITO_FISCAL', ncf: '',
    paymentCondition: 'CASH', dueDate: '', notes: '',
    ...cashPaymentValues(),
    ...withholdingDefaults(),
    taxes: taxesFormValues(),
    ...typeDefaults(itbisRate, type),
  }
}

/** Una línea tiene datos si se eligió o escribió algo más allá de los valores iniciales. */
export const lineHasData = (line: LineFormValues) =>
  line.productId !== '' || line.description.trim() !== '' || !/^0*(?:\.0*)?$/.test(line.unitCost.replace(/,/g, ''))

const LINE_KEYS = ['productId', 'description', 'quantity', 'unitCost', 'discountPercent', 'itbisRate'] as const

/** Campos que pueden recibir un error del servidor; el resto va al aviso general. */
export const PURCHASE_FORM_FIELDS = [
  'type', 'supplierId', 'documentDate', 'supplierInvoiceNumber', 'receiptType', 'ncf', 'paymentCondition', 'dueDate', ...CASH_PAYMENT_FIELDS, ...WITHHOLDING_FIELDS, 'notes',
  'lines', 'receptionStatus', 'warehouse', 'assetCategory', 'costType', 'servicesAmount',
  'taxes.selectiveTax', 'taxes.otherTaxes', 'taxes.legalTip', 'taxes.itbisToCost', 'taxes.itbisProportional',
  'expense.category', 'expense.concept', 'expense.amount', 'expense.itbisRate',
  ...Array.from({ length: MAX_LINES }, (_, i) => LINE_KEYS.map((key) => `lines.${i}.${key}`)).flat(),
] as Path<PurchaseFormValues>[]
