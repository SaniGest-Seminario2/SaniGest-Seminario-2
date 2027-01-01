import { skipToken } from '@reduxjs/toolkit/query'
import { useGetMoneyAccountsQuery } from '@/apis/money-accounts/moneyAccountsApi'
import { translator, type DocumentTranslator } from '@/shared/i18n'
import type { DetailItem } from '@/shared/lib/uiTypes'
import type { CashPaymentDetail } from '@/types/sharedLedger'


type CashOperation = CashPaymentDetail & { companyId: number; paymentCondition: 'CASH' | 'CREDIT'; status: string }

/**
 * Rows of a cash operation's record. What was recorded before the payment method was requested says "No especificado";
 * the account is omitted if the user cannot read the catalog.
 */
export function useCashPaymentItems(operation: CashOperation, doc: DocumentTranslator = translator('documents')): DetailItem[] {
  const { data } = useGetMoneyAccountsQuery(operation.paymentAccount ? { companyId: operation.companyId } : skipToken)
  if (operation.paymentCondition !== 'CASH') return []
  if (operation.paymentMethod === null) return operation.status === 'DRAFT' ? [] : [{ label: doc('paymentMethod'), value: doc('notSpecified') }]
  const account = data?.find((account) => account.id === operation.paymentAccount)?.name
  return [
    { label: doc('paymentMethod'), value: doc(`method_${operation.paymentMethod}`) },
    ...(account ? [{ label: doc('account'), value: account }] : []),
    ...(operation.paymentReference ? [{ label: doc('paymentReference'), value: operation.paymentReference }] : []),
  ]
}
