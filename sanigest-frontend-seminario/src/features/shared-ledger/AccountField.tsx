import { useEffect, useEffectEvent, useRef, type Ref } from 'react'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { useGetMoneyAccountsQuery } from '@/features/movements/api/movementsApi'
import type { MoneyAccountType } from '@/features/movements/model/types'
import { getErrorMessage } from '@/shared/api'
import { Alert, Button, SelectField } from '@/shared/ui'
import type { PaymentMethod } from './model/types'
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
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { data, error: loadError, isLoading, isFetching, refetch } = useGetMoneyAccountsQuery({ companyId })
  const lastMethod = useRef(method)
  const suggest = useEffectEvent((methodChanged: boolean) => {
    const wanted = TYPE_BY_METHOD[method]
    if (value !== '' && (!methodChanged || data?.find((a) => a.id === value)?.type === wanted)) return
    const candidates = (data ?? []).filter((a) => a.active && a.type === wanted)
    const usual = data?.find((a) => a.active && a.id === preferred)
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
  const options = (data ?? []).filter((a) => a.active || a.id === value)
    .map((a) => ({ value: a.id, label: a.active ? a.name : t('accountInactive', { name: a.name }) }))
  return (
    <SelectField {...rest} ref={ref} label={ACCOUNT_LABEL} required value={value} error={error}
      hint={data && options.length === 0 ? NO_ACCOUNTS : undefined}
      options={[{ value: '', label: isLoading ? t('loadingAccounts') : SELECT_ACCOUNT }, ...options]}
      onChange={(event) => onChange(event.target.value)} />
  )
}
