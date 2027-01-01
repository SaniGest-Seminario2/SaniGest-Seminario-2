import { skipToken } from '@reduxjs/toolkit/query'
import { usePermission } from '@/hooks/company/usePermission'
import { useGetCustomerQuery } from '@/apis/customers/customersApi'
import { useGetProductQuery } from '@/apis/products/productsApi'
import { useProductsAccess } from '@/hooks/access/productsAccess'
import { inactiveCustomerNote, inactiveProductNote } from '@/schemas/invoices'
import styles from './InvoiceForm.module.css'

/** 404 (it no longer exists) or `INACTIVE`: the server will reject the document with that customer or product. */
const isGone = (status: string | undefined, error: unknown) =>
  status === 'INACTIVE' || (typeof error === 'object' && error !== null && 'status' in error && error.status === 404)

/** The document stored a customer that is no longer active: its stored name is shown and changing it is requested. */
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
