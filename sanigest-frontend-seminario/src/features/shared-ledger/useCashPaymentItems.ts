import { skipToken } from '@reduxjs/toolkit/query'
import { useGetMoneyAccountsQuery } from '@/features/movements/api/movementsApi'
import type { DetailItem } from '@/shared/ui'
import type { CashPaymentDetail } from './model/cashPayment'
import { PAYMENT_METHOD_LABELS } from './model/types'

export const NOT_SPECIFIED = 'No especificado'

type Operation = CashPaymentDetail & { companyId: number; paymentCondition: 'CASH' | 'CREDIT'; status: string }

/**
 * Filas de la ficha de una operación de contado. Lo registrado antes de pedir el medio dice "No especificado"; la cuenta
 * se omite si el usuario no puede leer el catálogo.
 */
export function useCashPaymentItems(o: Operation): DetailItem[] {
  const { data } = useGetMoneyAccountsQuery(o.paymentAccount ? { companyId: o.companyId } : skipToken)
  if (o.paymentCondition !== 'CASH') return []
  if (o.paymentMethod === null) return o.status === 'DRAFT' ? [] : [{ label: 'Medio de pago', value: NOT_SPECIFIED }]
  const account = data?.find((a) => a.id === o.paymentAccount)?.name
  return [
    { label: 'Medio de pago', value: PAYMENT_METHOD_LABELS[o.paymentMethod] },
    ...(account ? [{ label: 'Cuenta', value: account }] : []),
    ...(o.paymentReference ? [{ label: 'Referencia del pago', value: o.paymentReference }] : []),
  ]
}
