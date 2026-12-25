import { skipToken } from '@reduxjs/toolkit/query'
import { Link } from 'react-router'
import { usePermission } from '@/features/company/usePermission'
import { Alert } from '@/shared/ui'
import { useGetInvoiceUsageQuery } from './api/invoicesApi'

const WARN_FROM = 0.8

/** Avisa antes de llegar al límite de facturas del plan, para que no sorprenda a mitad de una venta. */
export function InvoiceQuotaNotice({ companyId }: { companyId: number }) {
  const canRead = usePermission('SALES_READ')
  const canSeePlans = usePermission('SUBSCRIPTION_READ')
  const { currentData } = useGetInvoiceUsageQuery(canRead ? companyId : skipToken)
  if (!currentData?.max || currentData.used < currentData.max * WARN_FROM) return null
  const left = Math.max(0, currentData.max - currentData.used)
  const link = canSeePlans ? <Link to="/team/subscription">Ver planes</Link> : 'Avisa al propietario de la empresa.'
  return left === 0
    ? <Alert variant="error">La empresa ya emitió las {currentData.max} facturas de su plan este mes. Puedes guardar borradores. {link}</Alert>
    : <Alert>{left === 1 ? 'Queda 1 factura' : `Quedan ${left} facturas`} de las {currentData.max} que incluye el plan este mes. {link}</Alert>
}
