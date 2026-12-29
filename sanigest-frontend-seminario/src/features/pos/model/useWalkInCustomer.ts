import { useImportCustomersMutation, useLazyGetCustomersQuery } from '@/features/customers/api/customersApi'

export const WALK_IN_NAME = 'Consumidor final'
export const WALK_IN_INACTIVE = `El cliente «${WALK_IN_NAME}» está inactivo. Actívalo en Clientes o elige otro cliente.`

/**
 * Una factura siempre lleva un cliente: para quien no se identifica, la ficha «Consumidor final» de la empresa. Se crea
 * en la primera venta con la importación, que omite el nombre que ya existe: dos cajas a la vez no la duplican.
 */
export function useWalkInCustomer(companyId: number): () => Promise<string | null> {
  const [search] = useLazyGetCustomersQuery()
  const [importCustomers] = useImportCustomersMutation()
  const find = async () => {
    const page = await search({ companyId, q: WALK_IN_NAME, status: 'ACTIVE', size: 100, sort: 'name,asc' }).unwrap()
    return page.items.find((c) => c.fullName.trim().toLowerCase() === WALK_IN_NAME.toLowerCase())?.id ?? null
  }
  /** `null` si existe pero está inactivo. */
  return async () => {
    const existing = await find()
    if (existing) return existing
    await importCustomers({ companyId, validateOnly: false, rows: [{ customerType: 'INDIVIDUAL', fullName: WALK_IN_NAME }] }).unwrap()
    return find()
  }
}
