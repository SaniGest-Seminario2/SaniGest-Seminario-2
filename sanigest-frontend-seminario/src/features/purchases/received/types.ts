import type { AddedTaxes } from '@/features/shared-ledger/model/addedTaxes'
import type { Page } from '@/shared/api'
import { translator } from '@/shared/i18n'
import type { Amounts } from '@/shared/lib/decimal'
import type { PaymentCondition } from '../model/types'

const t = translator('purchases')

/** Contract: the backend's docs/received-invoice-api.md. */

export const RECEIVED_STATUSES = ['PENDING', 'APPROVED', 'REJECTED'] as const
/** The company's response to the supplier. */
export type ReceivedStatus = (typeof RECEIVED_STATUSES)[number]

export const RECEIVED_STATUS_LABELS: Readonly<Record<ReceivedStatus, string>> = {
  PENDING: t('received_PENDING'), APPROVED: t('received_APPROVED'), REJECTED: t('received_REJECTED'),
}

export type ReceivedLine = {
  description: string
  quantity: string
  unitPrice: string
  discountPercent: string
  itbisRate: string
  /** With discount and ITBIS. */
  total: string
}

/** Electronic invoice a supplier issued to the company. */
export type ReceivedInvoice = Amounts & {
  id: string
  /** Digits only. */
  issuerTaxId: string
  issuerName: string
  ncf: string
  issueDate: string
  paymentCondition: PaymentCondition
  dueDate: string | null
  /** Inside the total. */
  taxes: AddedTaxes
  receivedAt: string
  status: ReceivedStatus
  /** Reason, if it was rejected. */
  reason: string | null
  respondedBy: string | null
  respondedAt: string | null
  /** The response was already communicated to the supplier and to the DGII. */
  responseSent: boolean
  /** Supplier with the issuer's RNC; `null` if it is not registered. */
  supplierId: string | null
  /** What was registered with that supplier and e-NCF. */
  purchase: { id: string; number: string } | null
  /** Empty in the list. */
  lines: ReceivedLine[]
}

/** `available`: there is an invoicing provider that receives them. `simulated`: it is the development one. */
export type ReceivedInvoicesPage = Page<ReceivedInvoice> & { available: boolean; simulated: boolean }
export type ReceivedInvoicesParams = { companyId: number; page?: number; size?: number; search?: string; status?: ReceivedStatus }
export type ReceivedResponse = { decision: 'APPROVED' } | { decision: 'REJECTED'; reason: string }

/** Development only: which invoice the simulator makes up. */
export const SIMULATED_KINDS = ['SUPPLIES', 'RESTAURANT', 'TELECOM'] as const
export type SimulatedKind = (typeof SIMULATED_KINDS)[number]
export const SIMULATED_KIND_LABELS: Readonly<Record<SimulatedKind, string>> = {
  SUPPLIES: t('test_SUPPLIES'), RESTAURANT: t('test_RESTAURANT'), TELECOM: t('test_TELECOM'),
}

export const REASON_MAX = 250
export const receivedPath = (id: string) => `/purchases/received/${id}`
