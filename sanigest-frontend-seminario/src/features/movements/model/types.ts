import { PAYMENT_METHODS, type PaymentMethod } from '@/features/shared-ledger/model/types'

/**
 * Contrato de ingresos y egresos (docs/movement-api.md del backend; notas en ../api/contract.md). Si cambia algo, se
 * actualizan este archivo, el mock (src/mocks/movements.ts) y esas notas en el mismo PR.
 */

export { PAYMENT_METHODS, type PaymentMethod }

export const MOVEMENT_TYPES = ['INCOME', 'EXPENSE', 'INTERNAL_TRANSFER'] as const
export type MovementType = (typeof MOVEMENT_TYPES)[number]
export const MOVEMENT_ORIGINS = ['COLLECTION', 'CASH_SALE', 'SUPPLIER_PAYMENT', 'CASH_PURCHASE', 'CREDIT_NOTE_REFUND', 'SUPPLIER_NOTE',
  'MANUAL'] as const
export type MovementOrigin = (typeof MOVEMENT_ORIGINS)[number]
export const MONEY_ACCOUNT_TYPES = ['CASH', 'BANK', 'CARD'] as const
export type MoneyAccountType = (typeof MONEY_ACCOUNT_TYPES)[number]

export const TYPE_LABELS: Readonly<Record<MovementType, string>> = {
  INCOME: 'Ingreso', EXPENSE: 'Egreso', INTERNAL_TRANSFER: 'Transferencia interna',
}
export const ORIGIN_LABELS: Readonly<Record<MovementOrigin, string>> = {
  COLLECTION: 'Cobros de clientes', CASH_SALE: 'Ventas de contado', SUPPLIER_PAYMENT: 'Cuentas por pagar',
  CASH_PURCHASE: 'Compras de contado', CREDIT_NOTE_REFUND: 'Notas de crédito', SUPPLIER_NOTE: 'Notas de proveedores',
  MANUAL: 'Manual',
}
/** Como la maqueta: "Transferencia bancaria", para no confundirla con el tipo "Transferencia interna". */
export const METHOD_LABELS: Readonly<Record<PaymentMethod, string>> = {
  CASH: 'Efectivo', TRANSFER: 'Transferencia bancaria', CARD: 'Tarjeta', CHECK: 'Cheque',
}
export const ACCOUNT_TYPE_LABELS: Readonly<Record<MoneyAccountType, string>> = {
  CASH: 'Caja', BANK: 'Banco', CARD: 'Tarjetas por liquidar',
}

/** Cuenta de dinero de la empresa. No se borra: una inactiva no admite movimientos nuevos. */
export type MoneyAccount = { id: string; name: string; type: MoneyAccountType; active: boolean }
/** Lo que había en la cuenta al empezar ese día. */
export type StartingBalance = { amount: string; date: string }
/** Cuenta con sus saldos en el período consultado. Pueden ser negativos. */
export type AccountBalance = MoneyAccount & {
  startingBalance: string | null
  startingDate: string | null
  /** `null` los dos si no tiene saldo de partida o si es posterior al período. */
  openingBalance: string | null
  closingBalance: string | null
}
/** Cuenta citada por un movimiento, con su nombre actual. */
export type MoneyAccountRef = Pick<MoneyAccount, 'id' | 'name'>

/** Categorías de un movimiento manual. Una transferencia interna no lleva. */
export const MANUAL_CATEGORIES: Readonly<Record<MovementType, readonly string[]>> = {
  INCOME: ['Aportación de socios', 'Préstamo recibido', 'Intereses bancarios', 'Otros ingresos'],
  EXPENSE: ['Retiro de socios', 'Amortización de préstamo', 'Comisiones bancarias', 'Pago de impuestos', 'Otros egresos'],
  INTERNAL_TRANSFER: [],
}

/** Una entrada o salida efectiva de dinero. No se edita; una manual se puede anular. Dinero: string con 2 decimales, siempre positivo. */
export type MovementRow = {
  id: string
  /** `REC-…`, `FAC-…`, `PAG-…`, `CMP-…` o `MOV-…`, según el origen. */
  number: string
  date: string
  concept: string
  /** `null` en una transferencia interna. */
  category: string | null
  type: MovementType
  origin: MovementOrigin
  /** `null` en una transferencia interna y en las operaciones de contado anteriores a que se pidiera. */
  method: PaymentMethod | null
  amount: string
  /** Anulado: sigue en el listado, pero no cuenta en totales ni saldos. Solo los manuales. */
  voided: boolean
}

/** Tipos y tamaño que admite el soporte (`SupportPolicy` de billing-service). */
export const SUPPORT_TYPES = ['application/pdf', 'image/png', 'image/jpeg'] as const
export const SUPPORT_MAX_BYTES = 5 * 1024 * 1024
/** Datos del documento adjunto; el archivo se descarga aparte. `size` en bytes. */
export type MovementSupport = { fileName: string; contentType: string; size: number; uploadedBy: string; uploadedAt: string }

export type DayFlow = { day: string; income: string; expense: string }
export type CategoryTotal = { category: string; total: string }

/** Sobre **todo** el filtro (no solo la página), sin transferencias internas. El cliente no lo recalcula. */
export type MovementsSummary = {
  income: string
  expense: string
  /** `income − expense`; puede ser negativo. */
  net: string
  /** Suma de las cuentas con saldo; `null` si ninguna lo tiene. Solo dependen de las fechas del filtro. */
  openingBalance: string | null
  closingBalance: string | null
  /** Del día más antiguo al más reciente, solo los que tienen entradas o salidas. */
  byDay: DayFlow[]
  expensesByCategory: CategoryTotal[]
  /** Opciones del filtro Categoría: las del resto del filtro, sin aplicar `category`. */
  categories: string[]
}

export type MovementsPageData = {
  items: MovementRow[]
  page: number
  size: number
  totalElements: number
  totalPages: number
  summary: MovementsSummary
}

export type MovementListParams = {
  companyId: number
  page?: number
  size?: number
  search?: string
  from?: string
  to?: string
  type?: MovementType
  origin?: MovementOrigin
  method?: PaymentMethod
  category?: string
}

export type MovementDetail = MovementRow & {
  /** `null` en lo registrado antes de que se pidiera la cuenta. */
  account: MoneyAccountRef | null
  /** Solo en una transferencia interna. */
  destinationAccount: MoneyAccountRef | null
  party: string | null
  reference: string | null
  notes: string | null
  /** `invoiceId` de un cobro o venta, `purchaseId` de un pago o compra; `null` si es manual. */
  sourceId: string | null
  /** `null` en las operaciones de contado: la factura y la compra no guardan quién las registró. */
  createdBy: string | null
  createdAt: string
  /** Los tres, `null` si está vigente. */
  voidReason: string | null
  voidedBy: string | null
  voidedAt: string | null
  support: MovementSupport | null
}

type CreateCommon = {
  date: string
  concept: string
  /** Id de la cuenta. */
  account: string
  reference: string | null
  amount: string
  notes: string | null
}
/** Solo viajan los campos que muestra el formulario para ese tipo. */
export type CreateMovementRequest =
  | (CreateCommon & { type: 'INCOME' | 'EXPENSE'; category: string; method: PaymentMethod; party: string | null })
  | (CreateCommon & { type: 'INTERNAL_TRANSFER'; destinationAccount: string })
