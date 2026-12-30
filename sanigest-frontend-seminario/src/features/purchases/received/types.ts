import type { Schemas } from '@/shared/api'
import { translator } from '@/shared/i18n'

const t = translator('purchases')

/** Contract: the backend's docs/received-invoice-api.md. */

export const RECEIVED_STATUSES = ['PENDING', 'APPROVED', 'REJECTED'] as const
/** The company's response to the supplier. */
export type ReceivedStatus = (typeof RECEIVED_STATUSES)[number]

export const RECEIVED_STATUS_LABELS: Readonly<Record<ReceivedStatus, string>> = {
  PENDING: t('received_PENDING'), APPROVED: t('received_APPROVED'), REJECTED: t('received_REJECTED'),
}

export type ReceivedLine = Schemas['ReceivedInvoiceBody.Line']

/** Electronic invoice a supplier issued to the company. */
export type ReceivedInvoice = Schemas['ReceivedInvoiceBody']

/** `available`: there is an invoicing provider that receives them. `simulated`: it is the development one. */
export type ReceivedInvoicesPage = Schemas['ReceivedInvoicePageBody']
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
