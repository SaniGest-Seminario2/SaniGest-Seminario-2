import { skipToken } from '@reduxjs/toolkit/query'
import { useGetMoneyAccountsQuery } from '@/features/movements/api/movementsApi'
import { translator, type DocumentTranslator } from '@/shared/i18n'
import type { DetailItem } from '@/shared/ui'
import type { CashPaymentDetail } from './model/cashPayment'


type Operation = CashPaymentDetail & { companyId: number; paymentCondition: 'CASH' | 'CREDIT'; status: string }

/**
 * Filas de la ficha de una operación de contado. Lo registrado antes de pedir el medio dice "No especificado"; la cuenta
 * se omite si el usuario no puede leer el catálogo.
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
