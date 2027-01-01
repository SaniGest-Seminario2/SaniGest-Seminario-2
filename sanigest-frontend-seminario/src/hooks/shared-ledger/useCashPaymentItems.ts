import { skipToken } from '@reduxjs/toolkit/query'
import { useGetMoneyAccountsQuery } from '@/apis/money-accounts/moneyAccountsApi'
import { usePrintTranslator } from '@/hooks/common/usePrintTranslator'
import { accountLabel } from '@/services/shared-ledger/accountLabel'
import type { DetailItem } from '@/shared/lib/uiTypes'
import type { CashPaymentDetail } from '@/types/sharedLedger'

type CashOperation = CashPaymentDetail & { companyId: number; paymentCondition: 'CASH' | 'CREDIT'; status: string }

/**
 * Rows of a cash operation's record. What was recorded before the payment method was requested says "No especificado";
 * the account is omitted if the user cannot read the catalog. `taxDocument`, as in `usePrintTranslator`.
 */
export function useCashPaymentItems(operation: CashOperation, { taxDocument = false } = {}): DetailItem[] {
  const doc = usePrintTranslator('documents', { taxDocument })
  const accountTexts = usePrintTranslator('movements', { taxDocument })
  const { data } = useGetMoneyAccountsQuery(operation.paymentAccount ? { companyId: operation.companyId } : skipToken)
  if (operation.paymentCondition !== 'CASH') return []
  if (operation.paymentMethod === null) return operation.status === 'DRAFT' ? [] : [{ label: doc('paymentMethod'), value: doc('notSpecified') }]
  const account = data?.find((account) => account.id === operation.paymentAccount)
  return [
    { label: doc('paymentMethod'), value: doc(`method_${operation.paymentMethod}`) },
    ...(account ? [{ label: doc('account'), value: accountLabel(account, accountTexts) }] : []),
    ...(operation.paymentReference ? [{ label: doc('paymentReference'), value: operation.paymentReference }] : []),
  ]
}
