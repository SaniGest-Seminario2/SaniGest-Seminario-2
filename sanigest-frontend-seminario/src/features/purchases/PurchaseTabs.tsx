import { useGetPayableQuery } from '@/features/payables/api/payablesApi'
import { usePayablesAccess } from '@/features/payables/model/payablesAccess'
import { NO_PAYMENTS } from '@/features/payables/model/texts'
import { PaymentHistory } from '@/features/shared-ledger/PaymentHistory'
import { getErrorMessage } from '@/shared/api'
import { translator } from '@/shared/i18n'
import type { FromList } from '@/shared/lib/recordNavigation'
import { Alert, Button, LinkButton, Spinner } from '@/shared/ui'
import type { PurchaseDetail } from './model/types'
import { DRAFT_PAYMENTS, CASH_PAYMENTS, NO_PAYABLES_ACCESS } from './model/texts'

const t = translator('purchases')
const common = translator('common')
const doc = translator('documents')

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
    if (isFetching || !error) return <Spinner label={t('loadingPayments')} />
    return (
      <Alert variant="error">
        <p>{getErrorMessage(error)}</p>
        <Button variant="link" onClick={() => void refetch()}>{common('retry')}</Button>
      </Alert>
    )
  }
  return (
    <>
      <PaymentHistory title={doc('paymentHistory')} numberHeader={doc('paymentNumber')} payments={data.payments} canRead emptyText={NO_PAYMENTS} />
      <LinkButton to={`/payables/${p.id}`} state={from}>{t('seeInPayables')}</LinkButton>
    </>
  )
}
