import type { Page } from '@/shared/api'
import type { Amounts } from '@/shared/lib/decimal'
import type { PaymentCondition } from '../model/types'

/** Contrato: docs/received-invoice-api.md del backend. */

export const RECEIVED_STATUSES = ['PENDING', 'APPROVED', 'REJECTED'] as const
/** Respuesta de la empresa al proveedor. */
export type ReceivedStatus = (typeof RECEIVED_STATUSES)[number]

export const RECEIVED_STATUS_LABELS: Readonly<Record<ReceivedStatus, string>> = {
  PENDING: 'Por responder', APPROVED: 'Aprobada', REJECTED: 'Rechazada',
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

export const REASON_MAX = 250
export const receivedPath = (id: string) => `/purchases/received/${id}`
