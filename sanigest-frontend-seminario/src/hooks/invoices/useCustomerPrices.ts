import { skipToken } from '@reduxjs/toolkit/query'
import { useMemo } from 'react'
import { useGetCustomerPricesQuery } from '@/apis/invoices/invoicesApi'
import { ownUnitQuantity, type InUnit } from '@/services/products/units'
import { isIsoDate } from '@/shared/lib/businessDate'
import { addQuantities } from '@/shared/lib/quantity'
import type { CustomerPrice } from '@/types/invoices'

const NONE: readonly CustomerPrice[] = []

export type CustomerPrices = Readonly<Record<string, CustomerPrice>>

/**
 * Prices of the customer's lists, by item and for its own unit, for what a document has. An item that is not there has its own price; neither do they come
 * if they cannot be read: the server decides the price again when saving.
 *
 * @param date of the document
 */
export function useCustomerPrices(companyId: number, customerId: string, date: string,
  lines: readonly (InUnit & { productId: string; quantity: string })[]): { prices: CustomerPrices; isFetching: boolean } {
  // A price for a quantity looks at the whole document: the lines of the same item add up.
  const quantities = new Map<string, string>()
  for (const line of lines) {
    if (line.productId) quantities.set(line.productId, addQuantities(quantities.get(line.productId) ?? '0', ownUnitQuantity(line) ?? '0'))
  }
  const { data, isError, isUninitialized, isFetching } = useGetCustomerPricesQuery(customerId && isIsoDate(date) && quantities.size > 0
    ? { companyId, customerId, date, lines: [...quantities].map(([productId, quantity]) => ({ productId, quantity: Number(quantity) > 0 ? quantity : '1' })) } : skipToken)
  const found = isError || isUninitialized || !data ? NONE : data
  const prices = useMemo(() => Object.fromEntries(found.map((price) => [price.productId, price])), [found])
  return { prices, isFetching }
}
