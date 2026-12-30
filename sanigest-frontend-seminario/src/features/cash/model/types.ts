import type { Schemas } from '@/shared/api'
import { translator } from '@/shared/i18n'

const t = translator('cash')

/**
 * billing-service's cash register (the backend's docs/cash-api.md; notes in ../api/contract.md). If something
 * changes, this file, the mock (src/mocks/cash.ts) and those notes are updated in the same PR. Money: string with 2
 * decimals.
 */

/** The backend only has `CARD`: the mockup separates credit and debit, here it is a single "Tarjeta" option. */
export type TenderMethod = Tender['method']
export type SessionStatus = CashSession['status']

export const TENDER_METHODS = ['CASH', 'CARD', 'TRANSFER', 'CHECK'] as const satisfies readonly TenderMethod[]
export const SESSION_STATUSES = ['OPEN', 'CLOSED'] as const satisfies readonly SessionStatus[]
export const TENDER_METHOD_LABELS: Readonly<Record<TenderMethod, string>> = {
  CASH: t('methodCash'), CARD: t('methodCard'), TRANSFER: t('methodTransfer'), CHECK: t('methodCheck'),
}
export const SESSION_STATUS_LABELS: Readonly<Record<SessionStatus, string>> = { OPEN: t('statusOpenLabel'), CLOSED: t('statusClosedLabel') }
/** Payment methods that require a reference (the transfer's or the check's number). */
export const TENDERS_WITH_REFERENCE: readonly TenderMethod[] = ['TRANSFER', 'CHECK']

/** Totals of the shift, calculated by the server. */
export type SessionTotals = Schemas['CashSessionTotalsBody']

/** Cash invoice (`FAC-…`) or credit note (`NC-…`) that moved the shift's cash. */
export type CashDocument = Schemas['CashSessionDetailBody.Document']

/** Cash register shift: `CAJ-000001`, the company's sequence. A single open shift per user and company. */
export type CashSession = Schemas['CashSessionBody']

/** A payment method in the body of the `POST`. */
export type TenderInput = {
  method: TenderMethod
  /** Id of the account the money goes into. */
  account: string
  amount: string
  /** Only if it has a value. */
  reference?: string
}

export type Tender = Schemas['CashTenderBody']

/** Register collection: `RCJ-000001`. In the backend it creates one invoice payment per payment method, with the change deducted from the cash. */
export type Collection = Schemas['CashCollectionBody']

export type CashSessionDetail = Schemas['CashSessionDetailBody']

export type CashSessionsPage = Schemas['PageBody.CashSessionBody']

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

export type CreateCollectionResponse = Schemas['RegisteredCollectionBody']
