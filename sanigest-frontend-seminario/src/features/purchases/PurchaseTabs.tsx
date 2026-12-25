import { useGetPayableQuery } from '@/features/payables/api/payablesApi'
import { usePayablesAccess } from '@/features/payables/model/payablesAccess'
import { NO_PAYMENTS } from '@/features/payables/model/texts'
import { PaymentHistory } from '@/features/shared-ledger/PaymentHistory'
import { getErrorMessage } from '@/shared/api'
import type { FromList } from '@/shared/lib/recordNavigation'
import { Alert, Button, LinkButton, Spinner } from '@/shared/ui'
import type { PurchaseDetail } from './model/types'

export const DRAFT_PAYMENTS = 'Un borrador no genera pagos ni deuda. Regístralo para que cuente.'
export const CASH_PAYMENTS = 'Operación de contado: quedó pagada al registrarla.'
export const NO_PAYABLES_ACCESS = 'No tienes acceso a los pagos a proveedores.'
export const DOCUMENTS_TEXT = 'Todavía no se pueden adjuntar archivos. El número de factura y el NCF están en Detalle.'

/** Pagos hechos en Cuentas por pagar: solo los tiene un registro a crédito. */
export function Payments({ purchase: p }: { purchase: PurchaseDetail }) {
  const { canRead } = usePayablesAccess()
  if (p.status === 'DRAFT') return <p>{DRAFT_PAYMENTS}</p>
  if (p.paymentCondition === 'CASH') return <p>{CASH_PAYMENTS}</p>
  if (!canRead) return <Alert variant="info">{NO_PAYABLES_ACCESS}</Alert>
  return <CreditPayments purchase={p} />
}

function CreditPayments({ purchase: p }: { purchase: PurchaseDetail }) {
  const { data, error, isFetching, refetch } = useGetPayableQuery(
    { companyId: p.companyId, purchaseId: p.id }, { refetchOnMountOrArgChange: true })
  const from: FromList = { from: `/purchases/${p.id}?tab=payments` }
  if (!data) {
    if (isFetching || !error) return <Spinner label="Cargando pagos" />
    return (
      <Alert variant="error">
        <p>{getErrorMessage(error)}</p>
        <Button variant="link" onClick={() => void refetch()}>Reintentar</Button>
      </Alert>
    )
  }
  return (
    <>
      <PaymentHistory title="Historial de pagos" numberHeader="Comprobante" payments={data.payments} canRead emptyText={NO_PAYMENTS} />
      <LinkButton to={`/payables/${p.id}`} state={from}>Ver en Cuentas por pagar</LinkButton>
    </>
  )
}
