import { useGetPayableQuery } from '@/apis/payables/payablesApi'
import record from '@/components/common/record.module.css'
import { usePayablesAccess } from '@/hooks/access/payablesAccess'
import { NO_PAYMENTS } from '@/constants/payables'
import { PaymentHistory } from '@/components/shared-ledger/PaymentHistory'
import { getErrorMessage } from '@/errors/apiError'
import { useCashPaymentItems } from '@/hooks/shared-ledger/useCashPaymentItems'
import { translator } from '@/shared/i18n'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { subtractMoney } from '@/shared/lib/decimal'
import { formatMoney } from '@/shared/lib/money'
import type { FromList } from '@/shared/lib/recordNavigation'
import { Alert, Button, DetailList, LinkButton, Spinner } from '@/components/ui'
import type { PurchaseDetail } from '@/types/purchases'
import { DRAFT_PAYMENTS, CASH_PAYMENTS, NO_PAYABLES_ACCESS } from '@/constants/purchases'

const t = translator('purchases')
const common = translator('common')
const doc = translator('documents')
const ledger = translator('ledger')

/** Payments made in Cuentas por pagar; a cash document has only the one it was recorded with. */
export function PurchasePayments({ purchase }: { purchase: PurchaseDetail }) {
  const { canRead } = usePayablesAccess()
  if (purchase.status === 'DRAFT') return <p>{DRAFT_PAYMENTS}</p>
  if (purchase.paymentCondition === 'CASH') return <CashPayment purchase={purchase} />
  if (!canRead) return <Alert variant="info">{NO_PAYABLES_ACCESS}</Alert>
  return <CreditPayments purchase={purchase} />
}

/** The money that went out: what was withheld never reached the supplier. */
function CashPayment({ purchase }: { purchase: PurchaseDetail }) {
  const paymentItems = useCashPaymentItems(purchase)
  return (
    <div className={record.wide}>
      <p>{CASH_PAYMENTS}</p>
      <DetailList items={[
        { label: doc('date'), value: formatBusinessDate(purchase.documentDate) },
        { label: ledger('amount'), value: formatMoney(subtractMoney(subtractMoney(purchase.total, purchase.isrWithheld), purchase.itbisWithheld)) },
        ...paymentItems,
      ]} />
    </div>
  )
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
