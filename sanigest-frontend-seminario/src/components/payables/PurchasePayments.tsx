import { useGetPayableQuery } from '@/apis/payables/payablesApi'
import { usePayablesAccess } from '@/hooks/access/payablesAccess'
import { NO_PAYMENTS } from '@/constants/payables'
import { PaymentHistory } from '@/components/shared-ledger/PaymentHistory'
import { getErrorMessage } from '@/errors/apiError'
import { translator } from '@/shared/i18n'
import type { FromList } from '@/shared/lib/recordNavigation'
import { Alert, Button, LinkButton, Spinner } from '@/components/ui'
import type { PurchaseDetail } from '@/types/purchases'
import { DRAFT_PAYMENTS, CASH_PAYMENTS, NO_PAYABLES_ACCESS } from '@/constants/purchases'

const t = translator('purchases')
const common = translator('common')
const doc = translator('documents')

/** Payments made in Cuentas por pagar: only a document on credit has them. */
export function PurchasePayments({ purchase }: { purchase: PurchaseDetail }) {
  const { canRead } = usePayablesAccess()
  if (purchase.status === 'DRAFT') return <p>{DRAFT_PAYMENTS}</p>
  if (purchase.paymentCondition === 'CASH') return <p>{CASH_PAYMENTS}</p>
  if (!canRead) return <Alert variant="info">{NO_PAYABLES_ACCESS}</Alert>
  return <CreditPayments purchase={purchase} />
}

function CreditPayments({ purchase }: { purchase: PurchaseDetail }) {
  const { data, error, isFetching, refetch } = useGetPayableQuery(
    { companyId: purchase.companyId, purchaseId: purchase.id }, { refetchOnMountOrArgChange: true })
  const from: FromList = { from: `/purchases/${purchase.id}?tab=payments` }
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
      <LinkButton to={`/payables/${purchase.id}`} state={from}>{t('seeInPayables')}</LinkButton>
    </>
  )
}
