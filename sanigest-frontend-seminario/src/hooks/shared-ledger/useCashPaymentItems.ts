import { skipToken } from '@reduxjs/toolkit/query'
import { useGetMoneyAccountsQuery } from '@/apis/money-accounts/moneyAccountsApi'
import { translator, type DocumentTranslator } from '@/shared/i18n'
import type { DetailItem } from '@/shared/lib/uiTypes'
import type { CashPaymentDetail } from '@/types/sharedLedger'


type Operation = CashPaymentDetail & { companyId: number; paymentCondition: 'CASH' | 'CREDIT'; status: string }

/**
 * Rows of a cash operation's record. What was recorded before the payment method was requested says "No especificado";
 * the account is omitted if the user cannot read the catalog.
 */
export function useCashPaymentItems(o: Operation, doc: DocumentTranslator = translator('documents')): DetailItem[] {
  const { data } = useGetMoneyAccountsQuery(o.paymentAccount ? { companyId: o.companyId } : skipToken)
  if (o.paymentCondition !== 'CASH') return []
  if (o.paymentMethod === null) return o.status === 'DRAFT' ? [] : [{ label: doc('paymentMethod'), value: doc('notSpecified') }]
  const account = data?.find((a) => a.id === o.paymentAccount)?.name
  return [
    { label: doc('paymentMethod'), value: doc(`method_${o.paymentMethod}`) },
    ...(account ? [{ label: doc('account'), value: account }] : []),
    ...(o.paymentReference ? [{ label: doc('paymentReference'), value: o.paymentReference }] : []),
  ]
}
