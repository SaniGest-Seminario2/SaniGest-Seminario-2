import { useEffect, useEffectEvent, useRef, type Ref } from 'react'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { accountLabel } from '@/services/shared-ledger/accountLabel'
import { useGetMoneyAccountsQuery } from '@/apis/money-accounts/moneyAccountsApi'
import type { MoneyAccountType } from '@/types/moneyAccounts'
import { getErrorMessage } from '@/errors/apiError'
import { Alert, Button, SelectField } from '@/components/ui'
import type { PaymentMethod } from '@/types/sharedLedger'
import { translator } from '@/shared/i18n'

const t = translator('common')

const ACCOUNT_LABEL = t('account')
const SELECT_ACCOUNT = t('selectAccount')
const NO_ACCOUNTS = t('noAccounts')

/** The type of account where each payment method's money usually comes in or goes out. */
const TYPE_BY_METHOD: Readonly<Record<PaymentMethod, MoneyAccountType>> = { CASH: 'CASH', CARD: 'CARD', TRANSFER: 'BANK', CHECK: 'BANK' }

type Props = {
  method: PaymentMethod
  /** Id of the account, or empty. */
  value: string
  onChange: (accountId: string) => void
  /** The account proposed according to the payment method: the user did not choose it. */
  onSuggest: (accountId: string) => void
  /** The last one used with this payment method: it is proposed before any other, if it is still active. */
  preferred?: string
  onBlur?: () => void
  name?: string
  ref?: Ref<HTMLSelectElement>
  error?: string
  disabled?: boolean
}

/**
 * The money account of a collection, a payment or a cash operation. It proposes `preferred` or, if not, the only active one of
 * the type that corresponds to the payment method: with several (two banks, two cash accounts) the user chooses. One of another
 * type can be chosen.
 */
export function AccountField({ method, value, onChange, onSuggest, preferred, ref, error, ...rest }: Props) {
  const companyId = useActiveCompanyId() as number
  const { data, error: loadError, isLoading, isFetching, refetch } = useGetMoneyAccountsQuery({ companyId })
  const lastMethod = useRef(method)
  const suggest = useEffectEvent((methodChanged: boolean) => {
    const wanted = TYPE_BY_METHOD[method]
    if (value !== '' && (!methodChanged || data?.find((account) => account.id === value)?.type === wanted)) return
    const candidates = (data ?? []).filter((account) => account.active && account.type === wanted)
    const usual = data?.find((account) => account.active && account.id === preferred)
    const next = usual?.id ?? (candidates.length === 1 ? candidates[0].id : '')
    if (next !== value) onSuggest(next)
  })
  useEffect(() => {
    if (!data) return
    const methodChanged = lastMethod.current !== method
    lastMethod.current = method
    suggest(methodChanged)
  }, [data, method])

  if (loadError && !data) {
    return (
      <Alert variant="error">
        <p>{t('accountsFailed', { reason: getErrorMessage(loadError) })}</p>
        <Button variant="link" onClick={() => void refetch()} disabled={isFetching}>{t('retry')}</Button>
      </Alert>
    )
  }
  // An account saved in a draft may have been deactivated later: it is shown so that it gets changed.
  const options = (data ?? []).filter((account) => account.active || account.id === value)
    .map((account) => ({ value: account.id, label: account.active ? accountLabel(account) : t('accountInactive', { name: accountLabel(account) }) }))
  return (
    <SelectField {...rest} ref={ref} label={ACCOUNT_LABEL} required value={value} error={error}
      hint={data && options.length === 0 ? NO_ACCOUNTS : undefined}
      options={[{ value: '', label: isLoading ? t('loadingAccounts') : SELECT_ACCOUNT }, ...options]}
      onChange={(event) => onChange(event.target.value)} />
  )
}
