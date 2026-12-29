import { useImportCustomersMutation, useLazyGetCustomersQuery } from '@/features/customers/api/customersApi'
import { translator } from '@/shared/i18n'
import { WALK_IN_NAME } from './walkIn'

const t = translator('pos')

export { WALK_IN_NAME }
export const WALK_IN_INACTIVE = t('walkInInactive', { name: WALK_IN_NAME })

export const isWalkIn = (name: string) => name.trim().toLowerCase() === WALK_IN_NAME.toLowerCase()

/** Cliente activo con ese nombre exacto, o `null`. */
function useFindByName(companyId: number) {
  const [search] = useLazyGetCustomersQuery()
  return async (name: string) => {
    const page = await search({ companyId, q: name, status: 'ACTIVE', size: 100, sort: 'name,asc' }).unwrap()
    return page.items.find((c) => c.fullName.trim().toLowerCase() === name.trim().toLowerCase())?.id ?? null
  }
}

/**
 * Una factura siempre lleva un cliente: para quien no se identifica, la ficha «Consumidor final» de la empresa. Se crea
 * en la primera venta con la importación, que omite el nombre que ya existe: dos cajas a la vez no la duplican.
 */
export function useWalkInCustomer(companyId: number): () => Promise<string | null> {
  const findByName = useFindByName(companyId)
  const [importCustomers] = useImportCustomersMutation()
  const find = () => findByName(WALK_IN_NAME)
  /** `null` si existe pero está inactivo. */
  return async () => {
    const existing = await find()
    if (existing) return existing
    await importCustomers({ companyId, validateOnly: false, rows: [{ customerType: 'INDIVIDUAL', fullName: WALK_IN_NAME }] }).unwrap()
    return find()
  }
}

/**
 * Alta rápida de quien se lleva algo fiado: nombre y, si se quiere, teléfono. También con la importación: no crea otro
 * con el mismo nombre, y dos fichas de la misma persona repartirían su deuda. `null` si ese nombre ya existe.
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
