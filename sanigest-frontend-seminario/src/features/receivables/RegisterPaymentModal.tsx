import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { PaymentModal, type PaymentModalConfig } from '@/features/shared-ledger/PaymentModal'
import { translator } from '@/shared/i18n'
import { CashShiftNote } from './CashShiftNote'
import { useCreatePaymentMutation, useGetReceivableQuery } from './api/receivablesApi'
import { RECEIVABLE_PAYMENT_MESSAGES } from './model/schemas'
import type { CreatePaymentRequest, ReceivableDetail } from './model/types'
import { CHANGED, ALREADY_PAID, UNCERTAIN } from './model/texts'

const t = translator('receivables')

const CONFIG: PaymentModalConfig<ReceivableDetail, CreatePaymentRequest> = {
  texts: {
    title: t('collect'), afterLabel: t('balanceAfter'), changed: CHANGED, alreadyPaid: ALREADY_PAID, uncertain: UNCERTAIN,
    dateHint: (issueDate) => t('dateRange', { date: issueDate }), messages: RECEIVABLE_PAYMENT_MESSAGES,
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
  /** `null` = closed. */
  invoiceId: string | null
  onClose: () => void
  /** After recording, with the receipt's number. */
  onRegistered: (receiptNumber: string) => void
  /** The modal closed because, when it was read again after a 409, the invoice was already paid. */
  onAlreadyPaid: () => void
}

/** "Registrar cobro": the shared payment modal (`features/shared-ledger`) with the texts and the API of collections. */
export function RegisterPaymentModal({ invoiceId, ...rest }: Props) {
  return <PaymentModal config={CONFIG} accountId={invoiceId} {...rest} />
}
