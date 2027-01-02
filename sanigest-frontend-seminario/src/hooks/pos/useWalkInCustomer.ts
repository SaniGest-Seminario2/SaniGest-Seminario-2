import { skipToken } from '@reduxjs/toolkit/query'
import { useGetCustomersQuery, useImportCustomersMutation, useLazyGetCustomersQuery } from '@/apis/customers/customersApi'
import { usePermission } from '@/hooks/company/usePermission'
import { translator } from '@/shared/i18n'
import { WALK_IN_NAME } from '@/services/pos/walkInCustomer'
import type { CustomerListItem } from '@/types/customers'

const t = translator('pos')

export { WALK_IN_NAME }
export const WALK_IN_INACTIVE = t('walkInInactive', { name: WALK_IN_NAME })

export const isWalkIn = (name: string) => name.trim().toLowerCase() === WALK_IN_NAME.toLowerCase()

const byName = (companyId: number, name: string) => ({ companyId, q: name, status: 'ACTIVE', size: 100, sort: 'name,asc' }) as const
const idOf = (customers: readonly CustomerListItem[], name: string) =>
  customers.find((customer) => customer.fullName.trim().toLowerCase() === name.trim().toLowerCase())?.id ?? null

/** Active customer with that exact name, or `null`. */
function useFindByName(companyId: number) {
  const [search] = useLazyGetCustomersQuery()
  return async (name: string) => idOf((await search(byName(companyId, name)).unwrap()).items, name)
}

/** The record of whoever does not identify themselves, to know their prices before charging: `null` if it does not exist yet. */
export function useWalkInRecord(companyId: number, needed: boolean): { id: string | null; isFetching: boolean } {
  const canRead = usePermission('CUSTOMERS_READ')
  const { data, isFetching } = useGetCustomersQuery(needed && canRead ? byName(companyId, WALK_IN_NAME) : skipToken)
  return { id: needed && data ? idOf(data.items, WALK_IN_NAME) : null, isFetching }
}

/**
 * An invoice always has a customer: for whoever does not identify themselves, the company's «Consumidor final» record.
 * It is created on the first sale with the import, which skips the name that already exists: two registers at once do
 * not duplicate it.
 */
export function useWalkInCustomer(companyId: number): () => Promise<string | null> {
  const findByName = useFindByName(companyId)
  const [importCustomers] = useImportCustomersMutation()
  const findWalkInCustomer = () => findByName(WALK_IN_NAME)
  /** `null` if it exists but is inactive. */
  return async () => {
    const existing = await findWalkInCustomer()
    if (existing) return existing
    await importCustomers({ companyId, validateOnly: false, rows: [{ customerType: 'INDIVIDUAL', fullName: WALK_IN_NAME }] }).unwrap()
    return findWalkInCustomer()
  }
}

/**
 * Quick creation of whoever takes something on credit: name and, if wanted, phone number. Also with the import: it
 * does not create another one with the same name, and two records of the same person would split their debt. `null` if
 * that name already exists.
 */
export function useNewDebtor(companyId: number): (name: string, phone: string) => Promise<string | null> {
  const findByName = useFindByName(companyId)
  const [importCustomers] = useImportCustomersMutation()
  return async (fullName, primaryPhone) => {
    const { newCount } = await importCustomers({
      companyId, validateOnly: false, rows: [{ customerType: 'INDIVIDUAL', fullName, ...(primaryPhone ? { primaryPhone } : {}) }],
    }).unwrap()
    return newCount === 0 ? null : findByName(fullName)
  }
}
