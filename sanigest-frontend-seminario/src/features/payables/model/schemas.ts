import {
  ledgerPaymentSchema, toLedgerPaymentFields, type LedgerPaymentMessages, type PaymentFormOutput,
} from '@/features/shared-ledger/model/schemas'
import type { Bases } from '@/features/shared-ledger/model/withholding'
import { netTotal } from '@/features/purchases/model/supplierNotes'
import { translator } from '@/shared/i18n'
import { addMoney, fromCents, toCents } from '@/shared/lib/decimal'
import type { CreateSupplierPaymentRequest, PayableDetail } from './types'

const t = translator('payables')

/** Rules of the supplier payment: the common ones of `features/shared-ledger`, with the purchase's texts and version. */

export const AMOUNT_REQUIRED = t('amountRequired')
export const DATE_BEFORE_DOCUMENT = t('dateBeforeDocument')
export const PAYABLE_PAYMENT_MESSAGES: LedgerPaymentMessages = { amountRequired: AMOUNT_REQUIRED, dateBeforeMin: DATE_BEFORE_DOCUMENT }

export const supplierPaymentSchema = ({ balance, documentDate, today, available }: { balance: string; documentDate: string; today: string; available: Bases }) =>
  ledgerPaymentSchema({ balance, minDate: documentDate, today, withholding: { by: 'company', ...available } }, PAYABLE_PAYMENT_MESSAGES)

/** Cents that the rounding of several partial payments may leave: the last one takes them. */
const ROUNDING = 2n

/** The bases that correspond to a payment: the same proportion of the services and of the ITBIS as it pays of the total. */
export function proposedBases(p: Pick<PayableDetail, 'total' | 'credited' | 'debited' | 'payments' | 'withholdable'>, amount: string): Bases {
  const total = toCents(netTotal(p))
  const share = (left: string, withheld: readonly (string | undefined)[]) => {
    if (total <= 0n) return '0.00'
    const billed = toCents(left) + toCents(addMoney(...withheld.map((base) => base ?? '0.00')))
    const part = (billed * toCents(amount) * 2n + total) / (total * 2n)
    return part + ROUNDING >= toCents(left) ? left : fromCents(part)
  }
  return {
    isr: share(p.withholdable.isrBase, p.payments.map((x) => x.withholding?.isr?.base)),
    itbis: share(p.withholdable.itbisBase, p.payments.map((x) => x.withholding?.itbis?.base)),
  }
}

export function toSupplierPaymentRequest(values: PaymentFormOutput, purchaseVersion: number): CreateSupplierPaymentRequest {
  return { ...toLedgerPaymentFields(values), purchaseVersion }
}
