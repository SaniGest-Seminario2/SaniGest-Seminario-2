import {
  ledgerPaymentSchema, toLedgerPaymentFields, type LedgerPaymentMessages, type PaymentFormOutput,
} from '@/features/shared-ledger/model/schemas'
import type { Bases } from '@/features/shared-ledger/model/withholding'
import { netTotal } from '@/features/purchases/model/supplierNotes'
import { translator } from '@/shared/i18n'
import { addMoney, fromCents, toCents } from '@/shared/lib/decimal'
import type { CreateSupplierPaymentRequest, PayableDetail } from './types'

const t = translator('payables')

/** Reglas del pago a proveedores: las comunes de `features/shared-ledger`, con los textos y la versión de la compra. */

export const AMOUNT_REQUIRED = t('amountRequired')
export const DATE_BEFORE_DOCUMENT = t('dateBeforeDocument')
export const PAYABLE_PAYMENT_MESSAGES: LedgerPaymentMessages = { amountRequired: AMOUNT_REQUIRED, dateBeforeMin: DATE_BEFORE_DOCUMENT }

export const supplierPaymentSchema = ({ balance, documentDate, today, available }: { balance: string; documentDate: string; today: string; available: Bases }) =>
  ledgerPaymentSchema({ balance, minDate: documentDate, today, withholding: { by: 'company', ...available } }, PAYABLE_PAYMENT_MESSAGES)

/** Centavos que puede dejar el redondeo de varios pagos parciales: el último se los lleva. */
const ROUNDING = 2n

/** Las bases que corresponden a un pago: la misma proporción de los servicios y del ITBIS que paga del total. */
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
