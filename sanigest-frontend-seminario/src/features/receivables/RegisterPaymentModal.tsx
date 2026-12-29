import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { PaymentModal, type PaymentModalConfig } from '@/features/shared-ledger/PaymentModal'
import { CashShiftNote } from './CashShiftNote'
import { useCreatePaymentMutation, useGetReceivableQuery } from './api/receivablesApi'
import { RECEIVABLE_PAYMENT_MESSAGES } from './model/schemas'
import type { CreatePaymentRequest, ReceivableDetail } from './model/types'

export const CHANGED = 'La factura cambió; revisa el saldo.'
export const ALREADY_PAID = 'Esta factura ya está pagada.'
export const UNCERTAIN = 'No sabemos si el cobro se registró: la conexión tardó demasiado. Vuelve a intentarlo: no se registrará dos veces.'

const CONFIG: PaymentModalConfig<ReceivableDetail, CreatePaymentRequest> = {
  texts: {
    title: 'Registrar cobro', afterLabel: 'Saldo después del cobro', changed: CHANGED, alreadyPaid: ALREADY_PAID, uncertain: UNCERTAIN,
    dateHint: (issueDate) => `Entre la emisión (${issueDate}) y hoy.`, messages: RECEIVABLE_PAYMENT_MESSAGES,
  },
  useAccount: function useAccount(invoiceId) {
    const companyId = useAppSelector(selectActiveCompanyId) as number
    return useGetReceivableQuery({ companyId, invoiceId })
  },
  describe: (r) => ({
    number: r.invoiceNumber, party: r.customerName, balance: r.balance, minDate: r.issueDate, version: r.invoiceVersion,
    paymentStatus: r.paymentStatus,
    withholding: { by: 'customer', isr: r.isrWithholdable, itbis: r.itbisWithholdable },
  }),
  toRequest: (fields, invoiceVersion) => ({ ...fields, invoiceVersion }),
  useCreate: function useCreate() {
    const companyId = useAppSelector(selectActiveCompanyId) as number
    const [createPayment] = useCreatePaymentMutation()
    return (invoiceId, body, idempotencyKey) => createPayment({ companyId, invoiceId, body, idempotencyKey })
  },
  CashNote: CashShiftNote,
}

type Props = {
  /** `null` = cerrado. */
  invoiceId: string | null
  onClose: () => void
  /** Tras el registro, con el número del recibo. */
  onRegistered: (receiptNumber: string) => void
  /** El modal se cerró porque, al releerla tras un 409, la factura ya estaba pagada. */
  onAlreadyPaid: () => void
}

/** "Registrar cobro": el modal de pago compartido (`features/shared-ledger`) con los textos y la API de cobros. */
export function RegisterPaymentModal({ invoiceId, ...rest }: Props) {
  return <PaymentModal config={CONFIG} accountId={invoiceId} {...rest} />
}
