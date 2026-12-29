import type { Page } from '@/shared/api'
import { translator } from '@/shared/i18n'

const t = translator('cash')

/**
 * Caja y cobros de billing-service (docs/cash-api.md del backend; notas en ../api/contract.md). Si cambia algo, se
 * actualizan este archivo, el mock (src/mocks/cash.ts) y esas notas en el mismo PR. Dinero: string con 2 decimales.
 */

/** El backend solo tiene `CARD`: la maqueta separa crédito y débito, aquí es una sola opción "Tarjeta". */
export type TenderMethod = 'CASH' | 'CARD' | 'TRANSFER' | 'CHECK'
export type SessionStatus = 'OPEN' | 'CLOSED'

export const TENDER_METHODS = ['CASH', 'CARD', 'TRANSFER', 'CHECK'] as const satisfies readonly TenderMethod[]
export const SESSION_STATUSES = ['OPEN', 'CLOSED'] as const satisfies readonly SessionStatus[]
export const TENDER_METHOD_LABELS: Readonly<Record<TenderMethod, string>> = {
  CASH: t('methodCash'), CARD: t('methodCard'), TRANSFER: t('methodTransfer'), CHECK: t('methodCheck'),
}
export const SESSION_STATUS_LABELS: Readonly<Record<SessionStatus, string>> = { OPEN: t('statusOpenLabel'), CLOSED: t('statusClosedLabel') }
/** Medios que exigen referencia (número de la transferencia o del cheque). */
export const TENDERS_WITH_REFERENCE: readonly TenderMethod[] = ['TRANSFER', 'CHECK']

/** Totales del turno, calculados por el servidor. */
export type SessionTotals = {
  /** Suma de lo aplicado a facturas. */
  collected: string
  /** Efectivo recibido (antes del cambio). */
  cash: string
  /** Cambio entregado. */
  cashChange: string
  /** `cash − cashChange`. */
  netCash: string
  /** Tarjeta, transferencia y cheque. */
  otherMethods: string
  /** `openingFloat + cash − cashChange + cashSales − cashRefunds`. */
  expectedCash: string
  /** Número de cobros. */
  count: number
  /** Facturas de contado en efectivo que emitió el cajero durante el turno. */
  cashSales: string
  /** Lo que devolvió en efectivo con notas de crédito. */
  cashRefunds: string
}

/** Factura de contado (`FAC-…`) o nota de crédito (`NC-…`) que movió el efectivo del turno. */
export type CashDocument = { invoiceId: string; number: string; customerName: string; amount: string }

/** Turno de caja: `CAJ-000001`, correlativo de la empresa. Un único turno abierto por usuario y empresa. */
export type CashSession = {
  id: string
  number: string
  cashierId: string
  /** Nombre visible de quien lo abrió. */
  openedBy: string
  openedAt: string
  /** Desde aquí solo admite el arqueo. `null` en los turnos abiertos antes de pedir la duración: no vencen. */
  expiresAt: string | null
  /** Abierto y vencido, según el servidor. */
  expired: boolean
  openingFloat: string
  status: SessionStatus
  version: number
  totals: SessionTotals
  /** Solo en los cerrados. */
  countedCash: string | null
  /** `countedCash − expectedCash`; negativa si falta efectivo. */
  difference: string | null
  closedAt: string | null
  closedBy: string | null
  notes: string | null
}

/** Un medio en el cuerpo del `POST`. */
export type TenderInput = {
  method: TenderMethod
  /** Id de la cuenta donde entra el dinero. */
  account: string
  amount: string
  /** Solo si tiene valor. */
  reference?: string
}

export type Tender = {
  method: TenderMethod
  amount: string
  /** `null` si no hay. */
  reference?: string | null
  /** Solo en respuestas: el cobro de factura (`REC-…`) que creó este medio; `null` si no aplicó importe. */
  paymentId?: string | null
}

/** Cobro en caja: `RCJ-000001`. En el backend crea un pago de factura por medio, con el cambio descontado del efectivo. */
export type Collection = {
  id: string
  number: string
  invoiceId: string
  invoiceNumber: string
  customerName: string
  received: string
  applied: string
  change: string
  tenders: Tender[]
  notes: string | null
  createdAt: string
}

export type CashSessionDetail = CashSession & {
  /** Del más reciente al más antiguo. */
  collections: Collection[]
  sales: CashDocument[]
  refunds: CashDocument[]
}

export type CashSessionsPage = Page<CashSession>

export type CashSessionsParams = {
  companyId: number
  status?: SessionStatus
  /** Sobre la fecha de apertura (America/Santo_Domingo). */
  from?: string
  to?: string
  cashierId?: string
  page?: number
  size?: number
}

/** `durationHours`: de 1 a 12. */
export type OpenSessionRequest = { openingFloat: string; durationHours: number }
/** `version` impide sumar las horas dos veces: esta escritura no lleva `Idempotency-Key`. */
export type ExtendSessionRequest = { hours: number; version: number }
export type CloseSessionRequest = { countedCash: string; notes: string | null; version: number }

export type CreateCollectionRequest = {
  invoiceId: string
  invoiceVersion: number
  tenders: TenderInput[]
  notes: string | null
  sessionVersion: number
}

export type CreateCollectionResponse = {
  collection: Collection
  invoice: { balance: string; paymentStatus: 'PENDING' | 'PARTIAL' | 'PAID'; invoiceVersion: number }
  session: { totals: SessionTotals; version: number }
}
