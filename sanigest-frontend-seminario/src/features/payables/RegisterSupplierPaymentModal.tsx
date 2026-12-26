import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { PaymentModal, type PaymentModalConfig } from '@/features/shared-ledger/PaymentModal'
import { useCreateSupplierPaymentMutation, useGetPayableQuery } from './api/payablesApi'
import { PAYABLE_PAYMENT_MESSAGES, proposedBases } from './model/schemas'
import type { CreateSupplierPaymentRequest, PayableDetail } from './model/types'

export const PAY_TITLE = 'Registrar pago'
export const CHANGED = 'La compra cambió; revisa el saldo.'
export const ALREADY_PAID = 'Esta compra ya está pagada.'
export const UNCERTAIN = 'No sabemos si el pago se registró: el servidor tardó demasiado en responder. Reintenta: con la misma clave no se duplica.'

const CONFIG: PaymentModalConfig<PayableDetail, CreateSupplierPaymentRequest> = {
  texts: {
    title: PAY_TITLE, afterLabel: 'Saldo después del pago', changed: CHANGED, alreadyPaid: ALREADY_PAID, uncertain: UNCERTAIN,
    dateHint: (documentDate) => `Entre la fecha del documento (${documentDate}) y hoy.`, messages: PAYABLE_PAYMENT_MESSAGES,
  },
  useAccount: function useAccount(purchaseId) {
    const companyId = useAppSelector(selectActiveCompanyId) as number
    return useGetPayableQuery({ companyId, purchaseId })
  },
  describe: (p) => ({
    number: p.purchaseNumber, party: p.supplierName, balance: p.balance, minDate: p.documentDate, version: p.purchaseVersion,
    paymentStatus: p.paymentStatus,
    withholding: {
      by: 'company', isr: p.withholdable.isrBase, itbis: p.withholdable.itbisBase, usedIsrConcept: p.withholdable.isrConcept,
      supplierTaxId: p.withholdable.supplierTaxId, ncf: p.ncf, propose: (amount) => proposedBases(p, amount),
    },
  }),
  toRequest: (fields, purchaseVersion) => ({ ...fields, purchaseVersion }),
  useCreate: function useCreate() {
    const companyId = useAppSelector(selectActiveCompanyId) as number
    const [create] = useCreateSupplierPaymentMutation()
    return (purchaseId, body, idempotencyKey) => create({ companyId, purchaseId, body, idempotencyKey })
  },
}

type Props = {
  /** `null` = cerrado. */
  purchaseId: string | null
  onClose: () => void
  /** Tras el registro, con el número del comprobante (`PAG-…`). */
  onRegistered: (number: string) => void
  onAlreadyPaid: () => void
}

/** "Registrar pago": el mismo modal que el cobro (`features/shared-ledger`), con los textos y la API de pagos. */
export function RegisterSupplierPaymentModal({ purchaseId, ...rest }: Props) {
  return <PaymentModal config={CONFIG} accountId={purchaseId} {...rest} />
}
