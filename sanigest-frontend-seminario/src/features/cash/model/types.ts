import type { Page } from '@/shared/api'
import { translator } from '@/shared/i18n'

const t = translator('cash')

/**
 * billing-service's cash register (the backend's docs/cash-api.md; notes in ../api/contract.md). If something
 * changes, this file, the mock (src/mocks/cash.ts) and those notes are updated in the same PR. Money: string with 2
 * decimals.
 */

/** The backend only has `CARD`: the mockup separates credit and debit, here it is a single "Tarjeta" option. */
export type TenderMethod = 'CASH' | 'CARD' | 'TRANSFER' | 'CHECK'
export type SessionStatus = 'OPEN' | 'CLOSED'

export const TENDER_METHODS = ['CASH', 'CARD', 'TRANSFER', 'CHECK'] as const satisfies readonly TenderMethod[]
export const SESSION_STATUSES = ['OPEN', 'CLOSED'] as const satisfies readonly SessionStatus[]
export const TENDER_METHOD_LABELS: Readonly<Record<TenderMethod, string>> = {
  CASH: t('methodCash'), CARD: t('methodCard'), TRANSFER: t('methodTransfer'), CHECK: t('methodCheck'),
}
export const SESSION_STATUS_LABELS: Readonly<Record<SessionStatus, string>> = { OPEN: t('statusOpenLabel'), CLOSED: t('statusClosedLabel') }
/** Payment methods that require a reference (the transfer's or the check's number). */
export const TENDERS_WITH_REFERENCE: readonly TenderMethod[] = ['TRANSFER', 'CHECK']

/** Totals of the shift, calculated by the server. */
export type SessionTotals = {
  /** Sum of what was applied to invoices. */
  collected: string
  /** Cash received (before the change). */
  cash: string
  /** Change given. */
  cashChange: string
  /** `cash − cashChange`. */
  netCash: string
  /** Card, transfer and check. */
  otherMethods: string
  /** `openingFloat + cash − cashChange + cashSales − cashRefunds`. */
  expectedCash: string
  /** Number of collections. */
  count: number
  /** Cash invoices paid with cash that the cashier issued during the shift. */
  cashSales: string
  /** What they returned in cash with credit notes. */
  cashRefunds: string
}

/** Cash invoice (`FAC-…`) or credit note (`NC-…`) that moved the shift's cash. */
export type CashDocument = { invoiceId: string; number: string; customerName: string; amount: string }

/** Cash register shift: `CAJ-000001`, the company's sequence. A single open shift per user and company. */
export type CashSession = {
  id: string
  number: string
  cashierId: string
  /** Visible name of whoever opened it. */
  openedBy: string
  openedAt: string
  /** From here on it only accepts the count. `null` in the shifts opened before the duration was requested: they do not expire. */
  expiresAt: string | null
  /** Open and expired, according to the server. */
  expired: boolean
  openingFloat: string
  status: SessionStatus
  version: number
  totals: SessionTotals
  /** Only in the closed ones. */
  countedCash: string | null
  /** `countedCash − expectedCash`; negative if cash is short. */
  difference: string | null
  closedAt: string | null
  closedBy: string | null
  notes: string | null
}

/** A payment method in the body of the `POST`. */
export type TenderInput = {
  method: TenderMethod
  /** Id of the account the money goes into. */
  account: string
  amount: string
  /** Only if it has a value. */
  reference?: string
}

export type Tender = {
  method: TenderMethod
  amount: string
  /** `null` if there is none. */
  reference?: string | null
  /** Only in responses: the invoice payment (`REC-…`) this method created; `null` if it applied no amount. */
  paymentId?: string | null
}

/** Register collection: `RCJ-000001`. In the backend it creates one invoice payment per payment method, with the change deducted from the cash. */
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
  /** From most recent to oldest. */
  collections: Collection[]
  sales: CashDocument[]
  refunds: CashDocument[]
}

export type CashSessionsPage = Page<CashSession>

export type CashSessionsParams = {
  companyId: number
  status?: SessionStatus
  /** On the opening date (America/Santo_Domingo). */
  from?: string
  to?: string
  cashierId?: string
  page?: number
  size?: number
}

/** `durationHours`: from 1 to 12. */
export type OpenSessionRequest = { openingFloat: string; durationHours: number }
/** `version` prevents adding the hours twice: this write carries no `Idempotency-Key`. */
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
