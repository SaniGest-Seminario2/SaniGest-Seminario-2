import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { PaymentModal, type PaymentModalConfig } from '@/features/shared-ledger/PaymentModal'
import { translator } from '@/shared/i18n'
import { useCreateSupplierPaymentMutation, useGetPayableQuery } from './api/payablesApi'
import { PAYABLE_PAYMENT_MESSAGES, proposedBases } from './model/schemas'
import type { CreateSupplierPaymentRequest, PayableDetail } from './model/types'
import { PAY_TITLE, CHANGED, ALREADY_PAID, UNCERTAIN } from './model/texts'

const t = translator('payables')

const CONFIG: PaymentModalConfig<PayableDetail, CreateSupplierPaymentRequest> = {
  texts: {
    title: PAY_TITLE, afterLabel: t('balanceAfter'), changed: CHANGED, alreadyPaid: ALREADY_PAID, uncertain: UNCERTAIN,
    dateHint: (documentDate) => t('dateRange', { date: documentDate }), messages: PAYABLE_PAYMENT_MESSAGES,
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
  /** `null` = closed. */
  purchaseId: string | null
  onClose: () => void
  /** After recording, with the receipt's number (`PAG-…`). */
  onRegistered: (number: string) => void
  onAlreadyPaid: () => void
}

/** "Registrar pago": the same modal as the collection (`features/shared-ledger`), with the texts and the API of payments. */
export function RegisterSupplierPaymentModal({ purchaseId, ...rest }: Props) {
  return <PaymentModal config={CONFIG} accountId={purchaseId} {...rest} />
}
