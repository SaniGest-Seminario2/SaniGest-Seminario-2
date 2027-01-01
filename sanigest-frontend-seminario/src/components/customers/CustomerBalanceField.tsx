import { useReceivablesAccess } from '@/hooks/access/receivablesAccess'
import { RecordField } from '@/components/common/RecordTabs'
import { translator } from '@/shared/i18n'
import { formatMoney } from '@/shared/lib/money'
import { useGetCustomerBalancesQuery } from '@/apis/customers/customersApi'
import { BALANCE_ERROR } from '@/constants/customers'

const common = translator('common')

/** What the customer owes on invoices issued on credit. It is only drawn with `RECEIVABLES_READ`. */
export function CustomerBalanceField({ companyId, customerId }: { companyId: number; customerId: string }) {
  const { canRead } = useReceivablesAccess()
  const { data, isError } = useGetCustomerBalancesQuery(
    { companyId, customerIds: [customerId] }, { skip: !canRead, refetchOnMountOrArgChange: true })
  if (!canRead) return null
  const balance = data?.[0]?.outstandingBalance
  return <RecordField label={common('outstandingBalance')} value={balance ? formatMoney(balance) : isError ? BALANCE_ERROR : common('loading')} />
}
