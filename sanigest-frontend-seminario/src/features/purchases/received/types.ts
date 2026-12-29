import type { AddedTaxes } from '@/features/shared-ledger/model/addedTaxes'
import type { Page } from '@/shared/api'
import { translator } from '@/shared/i18n'
import type { Amounts } from '@/shared/lib/decimal'
import type { PaymentCondition } from '../model/types'

const t = translator('purchases')

/** Contrato: docs/received-invoice-api.md del backend. */

export const RECEIVED_STATUSES = ['PENDING', 'APPROVED', 'REJECTED'] as const
/** Respuesta de la empresa al proveedor. */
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
  /** Con descuento e ITBIS. */
  total: string
}

/** Factura electrónica que un proveedor emitió a la empresa. */
export type ReceivedInvoice = Amounts & {
  id: string
  /** Solo dígitos. */
  issuerTaxId: string
  issuerName: string
  ncf: string
  issueDate: string
  paymentCondition: PaymentCondition
  dueDate: string | null
  /** Dentro del total. */
  taxes: AddedTaxes
  receivedAt: string
  status: ReceivedStatus
  /** Motivo, si se rechazó. */
  reason: string | null
  respondedBy: string | null
  respondedAt: string | null
  /** La respuesta ya se comunicó al proveedor y a la DGII. */
  responseSent: boolean
  /** Proveedor con el RNC del emisor; `null` si no está registrado. */
  supplierId: string | null
  /** Lo registrado con ese proveedor y e-NCF. */
  purchase: { id: string; number: string } | null
  /** Vacío en el listado. */
  lines: ReceivedLine[]
}

/** `available`: hay un proveedor de facturación que las recibe. `simulated`: es el de desarrollo. */
export type ReceivedInvoicesPage = Page<ReceivedInvoice> & { available: boolean; simulated: boolean }
export type ReceivedInvoicesParams = { companyId: number; page?: number; size?: number; search?: string; status?: ReceivedStatus }
export type ReceivedResponse = { decision: 'APPROVED' } | { decision: 'REJECTED'; reason: string }

/** Solo desarrollo: qué factura inventa el simulador. */
export const SIMULATED_KINDS = ['SUPPLIES', 'RESTAURANT', 'TELECOM'] as const
export type SimulatedKind = (typeof SIMULATED_KINDS)[number]
export const SIMULATED_KIND_LABELS: Readonly<Record<SimulatedKind, string>> = {
  SUPPLIES: t('test_SUPPLIES'), RESTAURANT: t('test_RESTAURANT'), TELECOM: t('test_TELECOM'),
}

export const REASON_MAX = 250
export const receivedPath = (id: string) => `/purchases/received/${id}`
