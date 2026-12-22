import { normalizeMoney } from '@/shared/lib/money'
import { normalizeQuantity } from '@/shared/lib/quantity'
import { typeDefaults, type PurchaseFormOutput, type PurchaseFormValues } from './schemas'
import type { CreatePurchaseRequest, PurchaseDetail, PurchaseStatus } from './types'

/** `"10"` → `"10.00"`: porcentajes y tasas viajan con 2 decimales. */
const percentText = (value: string) => normalizeMoney(value) ?? value
const quantityText = (value: string) => normalizeQuantity(value) ?? value

/** Formulario ya validado → cuerpo del `POST`/`PUT`. No se envía lo vacío ni lo que no aplica. */
export function toPurchaseRequest(values: PurchaseFormOutput, status: PurchaseStatus): CreatePurchaseRequest {
  const common = {
    supplierId: values.supplierId,
    documentDate: values.documentDate,
    receiptType: values.receiptType,
    paymentCondition: values.paymentCondition,
    status,
    ...(values.supplierInvoiceNumber ? { supplierInvoiceNumber: values.supplierInvoiceNumber } : {}),
    ...(values.receiptType !== 'OTRO' && values.ncf ? { ncf: values.ncf } : {}),
    ...(values.paymentCondition === 'CREDIT' ? { dueDate: values.dueDate } : {}),
    ...(values.notes ? { notes: values.notes } : {}),
  }
  const amounts = (line: { quantity: string; unitCost: string; discountPercent: string; itbisRate: string }) => ({
    quantity: quantityText(line.quantity), unitCost: line.unitCost,
    ...(line.discountPercent.trim() ? { discountPercent: percentText(line.discountPercent) } : {}), itbisRate: percentText(line.itbisRate),
  })
  switch (values.type) {
    case 'PURCHASE':
      return {
        ...common, type: 'PURCHASE', receptionStatus: values.receptionStatus,
        lines: values.lines.map((line) => ({ productId: line.productId, ...amounts(line) })),
        ...(values.warehouse ? { warehouse: values.warehouse } : {}),
      }
    case 'ASSET':
      return {
        ...common, type: 'ASSET', assetCategory: values.assetCategory,
        lines: values.lines.map((line) => ({ description: line.description, ...amounts(line) })),
      }
    case 'EXPENSE':
      return { ...common, type: 'EXPENSE', expense: { ...values.expense, itbisRate: percentText(values.expense.itbisRate) } }
  }
}

/** `"18.00"` → `"18"`: así se muestran las tasas y los descuentos en los campos. */
export const trimPercent = (value: string) => value.replace(/\.0+$/, '').replace(/(\.\d*?)0+$/, '$1')

/** Borrador guardado → valores del formulario. Lo que no aplica al tipo queda con sus valores iniciales. */
export function toPurchaseFormValues(detail: PurchaseDetail, itbisRate: string): PurchaseFormValues {
  const defaults = typeDefaults(itbisRate)
  return {
    type: detail.type,
    supplierId: detail.supplierId,
    documentDate: detail.documentDate,
    supplierInvoiceNumber: detail.supplierInvoiceNumber ?? '',
    receiptType: detail.receiptType,
    ncf: detail.ncf ?? '',
    paymentCondition: detail.paymentCondition,
    dueDate: detail.dueDate ?? '',
    notes: detail.notes ?? '',
    lines: detail.lines.length === 0 ? defaults.lines : detail.lines.map((line) => ({
      productId: line.productId ?? '', description: line.description ?? '', quantity: line.quantity, unitCost: line.unitCost,
      discountPercent: trimPercent(line.discountPercent), itbisRate: line.itbisRate,
    })),
    receptionStatus: detail.receptionStatus ?? defaults.receptionStatus,
    warehouse: detail.warehouse ?? '',
    assetCategory: detail.assetCategory ?? defaults.assetCategory,
    expense: detail.expense
      ? { category: detail.expense.category, concept: detail.expense.concept, amount: detail.expense.amount, itbisRate: detail.expense.itbisRate }
      : defaults.expense,
  }
}

/** Ruta de un issue de zod → la del contrato (`lines[0].quantity`), para el mock. */
export const toApiPath = (path: readonly PropertyKey[]) =>
  path.map((part, i) => (typeof part === 'number' ? `[${part}]` : `${i === 0 ? '' : '.'}${String(part)}`)).join('')

// === Fechas de negocio (`AAAA-MM-DD`, America/Santo_Domingo) ===

const businessDate = new Intl.DateTimeFormat('en-CA', { timeZone: 'America/Santo_Domingo', year: 'numeric', month: '2-digit', day: '2-digit' })

/** Hoy en Santo Domingo, sin depender de la zona del navegador. */
export const todayIso = (now: Date = new Date()) => businessDate.format(now)

export function addDays(isoDate: string, days: number): string {
  const [y, m, d] = isoDate.split('-').map(Number)
  return new Date(Date.UTC(y, m - 1, d + days)).toISOString().slice(0, 10)
}

/** `"2026-12-05"` → `"05/12/2026"`. */
export function formatBusinessDate(isoDate: string | null): string {
  if (!isoDate) return '—'
  const [y, m, d] = isoDate.split('-')
  return `${d}/${m}/${y}`
}
