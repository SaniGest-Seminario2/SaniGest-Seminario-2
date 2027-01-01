import {
  ledgerPaymentSchema, toLedgerPaymentFields, type LedgerPaymentMessages, type PaymentFormOutput,
} from './sharedLedger'
import type { WithholdingBases } from '@/services/shared-ledger/withholding'
import { netTotal } from '@/services/purchases/supplierNotes'
import { translator } from '@/shared/i18n'
import { addMoney, fromCents, toCents } from '@/shared/lib/decimal'
import type { CreateSupplierPaymentRequest, PayableDetail } from '@/types/payables'

const t = translator('payables')

/** Rules of the supplier payment: the common ones of `schemas/sharedLedger.ts`, with the purchase's texts and version. */

export const AMOUNT_REQUIRED = t('amountRequired')
export const DATE_BEFORE_DOCUMENT = t('dateBeforeDocument')
export const PAYABLE_PAYMENT_MESSAGES: LedgerPaymentMessages = { amountRequired: AMOUNT_REQUIRED, dateBeforeMin: DATE_BEFORE_DOCUMENT }

export const supplierPaymentSchema = ({ balance, documentDate, today, available }: { balance: string; documentDate: string; today: string; available: WithholdingBases }) =>
  ledgerPaymentSchema({ balance, minDate: documentDate, today, withholding: { by: 'company', ...available } }, PAYABLE_PAYMENT_MESSAGES)

/** Cents that the rounding of several partial payments may leave: the last one takes them. */
const ROUNDING = 2n

/** The bases that correspond to a payment: the same proportion of the services and of the ITBIS as it pays of the total. */
export function proposedBases(payable: Pick<PayableDetail, 'total' | 'credited' | 'debited' | 'payments' | 'withholdable'>, amount: string): WithholdingBases {
  const total = toCents(netTotal(payable))
  const proportionalBase = (left: string, withheld: readonly (string | undefined)[]) => {
    if (total <= 0n) return '0.00'
    const billed = toCents(left) + toCents(addMoney(...withheld.map((base) => base ?? '0.00')))
    const part = (billed * toCents(amount) * 2n + total) / (total * 2n)
    return part + ROUNDING >= toCents(left) ? left : fromCents(part)
  }
  return {
    isr: proportionalBase(payable.withholdable.isrBase, payable.payments.map((payment) => payment.withholding?.isr?.base)),
    itbis: proportionalBase(payable.withholdable.itbisBase, payable.payments.map((payment) => payment.withholding?.itbis?.base)),
  }
}

export function toSupplierPaymentRequest(values: PaymentFormOutput, purchaseVersion: number): CreateSupplierPaymentRequest {
  return { ...toLedgerPaymentFields(values), purchaseVersion }
}
