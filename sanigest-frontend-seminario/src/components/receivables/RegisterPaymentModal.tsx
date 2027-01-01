import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { PaymentModal, type PaymentModalConfig } from '@/components/shared-ledger/PaymentModal'
import { translator } from '@/shared/i18n'
import { CashShiftNote } from './CashShiftNote'
import { useCreatePaymentMutation, useGetReceivableQuery } from '@/apis/receivables/receivablesApi'
import { RECEIVABLE_PAYMENT_MESSAGES } from '@/schemas/receivables'
import type { CreatePaymentRequest, ReceivableDetail } from '@/types/receivables'
import { CHANGED, ALREADY_PAID, UNCERTAIN } from '@/constants/receivables'

const t = translator('receivables')

const CONFIG: PaymentModalConfig<ReceivableDetail, CreatePaymentRequest> = {
  texts: {
    title: t('collect'), afterLabel: t('balanceAfter'), changed: CHANGED, alreadyPaid: ALREADY_PAID, uncertain: UNCERTAIN,
    dateHint: (issueDate) => t('dateRange', { date: issueDate }), messages: RECEIVABLE_PAYMENT_MESSAGES,
  },
  useAccount: function useAccount(invoiceId) {
    const companyId = useActiveCompanyId() as number
    return useGetReceivableQuery({ companyId, invoiceId })
  },
  describe: (receivable) => ({
    number: receivable.invoiceNumber, party: receivable.customerName, balance: receivable.balance, minDate: receivable.issueDate, version: receivable.invoiceVersion,
    paymentStatus: receivable.paymentStatus,
    withholding: { by: 'customer', isr: receivable.isrWithholdable, itbis: receivable.itbisWithholdable },
  }),
  toRequest: (fields, invoiceVersion) => ({ ...fields, invoiceVersion }),
  useCreate: function useCreate() {
    const companyId = useActiveCompanyId() as number
    const [createPayment] = useCreatePaymentMutation()
    return (invoiceId, body, idempotencyKey) => createPayment({ companyId, invoiceId, body, idempotencyKey })
  },
  CashNote: CashShiftNote,
}

type Props = {
  /** `null` = closed. */
  invoiceId: string | null
  onClose: () => void
  /** After recording, with the receipt's number. */
  onRegistered: (receiptNumber: string) => void
  /** The modal closed because, when it was read again after a 409, the invoice was already paid. */
  onAlreadyPaid: () => void
}

/** "Registrar cobro": the shared payment modal (`components/shared-ledger`) with the texts and the API of collections. */
export function RegisterPaymentModal({ invoiceId, ...rest }: Props) {
  return <PaymentModal config={CONFIG} accountId={invoiceId} {...rest} />
}
