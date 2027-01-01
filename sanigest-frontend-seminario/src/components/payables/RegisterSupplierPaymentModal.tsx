import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { PaymentModal, type PaymentModalConfig } from '@/components/shared-ledger/PaymentModal'
import { translator } from '@/shared/i18n'
import { useCreateSupplierPaymentMutation, useGetPayableQuery } from '@/apis/payables/payablesApi'
import { PAYABLE_PAYMENT_MESSAGES, proposedBases } from '@/schemas/payables'
import type { CreateSupplierPaymentRequest, PayableDetail } from '@/types/payables'
import { PAY_TITLE, CHANGED, ALREADY_PAID, UNCERTAIN } from '@/constants/payables'

const t = translator('payables')

const CONFIG: PaymentModalConfig<PayableDetail, CreateSupplierPaymentRequest> = {
  texts: {
    title: PAY_TITLE, afterLabel: t('balanceAfter'), changed: CHANGED, alreadyPaid: ALREADY_PAID, uncertain: UNCERTAIN,
    dateHint: (documentDate) => t('dateRange', { date: documentDate }), messages: PAYABLE_PAYMENT_MESSAGES,
  },
  useAccount: function useAccount(purchaseId) {
    const companyId = useActiveCompanyId() as number
    return useGetPayableQuery({ companyId, purchaseId })
  },
  describe: (payable) => ({
    number: payable.purchaseNumber, party: payable.supplierName, balance: payable.balance, minDate: payable.documentDate, version: payable.purchaseVersion,
    paymentStatus: payable.paymentStatus,
    withholding: {
      by: 'company', isr: payable.withholdable.isrBase, itbis: payable.withholdable.itbisBase, usedIsrConcept: payable.withholdable.isrConcept,
      supplierTaxId: payable.withholdable.supplierTaxId, ncf: payable.ncf, propose: (amount) => proposedBases(payable, amount),
    },
  }),
  toRequest: (fields, purchaseVersion) => ({ ...fields, purchaseVersion }),
  useCreate: function useCreate() {
    const companyId = useActiveCompanyId() as number
    const [create] = useCreateSupplierPaymentMutation()
    return (purchaseId, body, idempotencyKey) => create({ companyId, purchaseId, body, idempotencyKey })
  },
}

type Props = {
  /** `null` = closed. */
  purchaseId: string | null
  onClose: () => void
  /** After recording, with the receipt's number (`PAG-…`). */
  onRegistered: (number: string) => void
  onAlreadyPaid: () => void
}

/** "Registrar pago": the same modal as the collection (`components/shared-ledger`), with the texts and the API of payments. */
export function RegisterSupplierPaymentModal({ purchaseId, ...rest }: Props) {
  return <PaymentModal config={CONFIG} accountId={purchaseId} {...rest} />
}
