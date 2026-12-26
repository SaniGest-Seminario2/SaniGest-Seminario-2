import { skipToken } from '@reduxjs/toolkit/query'
import { usePermission } from '@/features/company/usePermission'
import { useGetCustomerQuery } from '@/features/customers/api/customersApi'
import { useGetProductQuery } from '@/features/products/api/productsApi'
import { useProductsAccess } from '@/features/products/model/productsAccess'
import { inactiveCustomerNote, inactiveProductNote } from './model/schemas'
import styles from './InvoiceForm.module.css'

/** 404 (ya no existe) o `INACTIVE`: el servidor rechazará el documento con ese cliente o producto. */
const isGone = (status: string | undefined, error: unknown) =>
  status === 'INACTIVE' || (typeof error === 'object' && error !== null && 'status' in error && error.status === 404)

/** El documento guardó un cliente que ya no está activo: se muestra su nombre guardado y se pide cambiarlo. */
export function InactiveCustomerNote({ companyId, id, name }: { companyId: number; id: string; name: string }) {
  const canRead = usePermission('CUSTOMERS_READ')
  const { data, error } = useGetCustomerQuery(canRead ? { companyId, id } : skipToken)
  if (!isGone(data?.status, error)) return null
  return <p className={styles.error} role="status">{inactiveCustomerNote(name)}</p>
}

export function InactiveProductNote({ companyId, id, name }: { companyId: number; id: string; name: string }) {
  const { canRead } = useProductsAccess()
  const { data, error } = useGetProductQuery(canRead ? { companyId, id } : skipToken)
  if (!isGone(data?.status, error)) return null
  return <p className={styles.error} role="status">{inactiveProductNote(name)}</p>
}
