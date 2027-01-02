import { zodResolver } from '@hookform/resolvers/zod'
import { useState } from 'react'
import { Controller, useForm } from 'react-hook-form'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { getErrorMessage, isApiError } from '@/errors/apiError'
import { FormNotice } from '@/components/common/FormNotice'
import { applyServerErrors } from '@/errors/applyServerErrors'
import { useSingleSubmit } from '@/hooks/common/useSingleSubmit'
import { translator } from '@/shared/i18n'
import { todayIso } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import { Actions, Alert, Button, CheckboxField, Modal, MoneyInput, SelectField, Spinner, TextField } from '@/components/ui'
import {
  useGetAccountBalancesQuery, useSaveMoneyAccountMutation, useSetStartingBalanceMutation,
} from '@/apis/money-accounts/moneyAccountsApi'
import { accountLabel } from '@/services/shared-ledger/accountLabel'
import { ACCOUNT_NAME_MAX, accountSchema, startingBalanceSchema, type AccountFormValues } from '@/schemas/movements'
import {
  ACCOUNT_TYPE_LABELS, MONEY_ACCOUNT_TYPES, type AccountBalance, type MoneyAccount, type StartingBalance,
} from '@/types/moneyAccounts'
import styles from './Movements.module.css'
import { ACCOUNTS_TITLE, ACCOUNTS_NOTE, ADD_ACCOUNT, DUPLICATE_ACCOUNT, STARTING_LABEL, STARTING_NOTE, NO_ACCOUNT_BALANCE } from '@/constants/movements'

const t = translator('movements')
const common = translator('common')
const doc = translator('documents')

const TYPE_OPTIONS = MONEY_ACCOUNT_TYPES.map((value) => ({ value, label: ACCOUNT_TYPE_LABELS[value] }))

/** Catalog of the company's accounts, with their current balance. It requires `FINANCE_MANAGE`: whoever opens it already checked it. */
export function AccountsModal({ open, onClose }: { open: boolean; onClose: () => void }) {
  const [busy, setBusy] = useState(false)
  return (
    <Modal open={open} title={ACCOUNTS_TITLE} onClose={onClose} busy={busy} className={styles.formModal}>
      {open && <AccountsList onBusy={setBusy} />}
    </Modal>
  )
}

function AccountsList({ onBusy }: { onBusy: (busy: boolean) => void }) {
  const companyId = useActiveCompanyId() as number
  const { data, error, isFetching, refetch } = useGetAccountBalancesQuery({ companyId }, { refetchOnMountOrArgChange: true })
  /** `'new'`, the account being edited or `null` (the list). */
  const [editing, setEditing] = useState<MoneyAccount | 'new' | null>(null)
  const [starting, setStarting] = useState<AccountBalance | null>(null)

  if (editing) {
    return <AccountForm account={editing === 'new' ? undefined : editing} companyId={companyId} onBusy={onBusy} onDone={() => setEditing(null)} />
  }
  if (starting) {
    return <StartingBalanceForm account={starting} companyId={companyId} onBusy={onBusy} onDone={() => setStarting(null)} />
  }
  if (!data) {
    return error && !isFetching
      ? (
        <Alert variant="error">
          <p>{getErrorMessage(error)}</p>
          <Button variant="link" onClick={() => void refetch()}>{common('retry')}</Button>
        </Alert>
      )
      : <Spinner />
  }
  return (
    <>
      <p className={styles.note}>{ACCOUNTS_NOTE}</p>
      <ul className={styles.accounts}>
        {data.map((account) => (
          <li key={account.id}>
            <span>
              <strong>{accountLabel(account)}</strong>
              <small>{ACCOUNT_TYPE_LABELS[account.type]}{!account.active && ` · ${t('inactive')}`}</small>
              <small>{account.closingBalance === null ? NO_ACCOUNT_BALANCE : t('accountBalance', { amount: formatMoney(account.closingBalance) })}</small>
            </span>
            <span className={styles.accountActions}>
              <Button variant="secondary" onClick={() => setStarting(account)} aria-label={t('startingOf', { name: accountLabel(account) })}>{STARTING_LABEL}</Button>
              <Button variant="secondary" onClick={() => setEditing(account)} aria-label={t('editAccount', { name: accountLabel(account) })}>{common('edit')}</Button>
            </span>
          </li>
        ))}
      </ul>
      <Actions><Button onClick={() => setEditing('new')}>{ADD_ACCOUNT}</Button></Actions>
    </>
  )
}

type FormProps = { account?: MoneyAccount; companyId: number; onBusy: (busy: boolean) => void; onDone: () => void }

function AccountForm({ account, companyId, onBusy, onDone }: FormProps) {
  const { register, handleSubmit, setError, formState: { errors } } = useForm<AccountFormValues>({
    resolver: zodResolver(accountSchema),
    defaultValues: { name: account ? accountLabel(account) : '', type: account?.type ?? 'BANK', active: account?.active ?? true },
  })
  const [save] = useSaveMoneyAccountMutation()
  const [notice, setNotice] = useState<string | null>(null)

  async function send(values: AccountFormValues) {
    onBusy(true)
    try {
      // The system's name is translated: while it is not changed, the account stays without one of its own.
      const name = account?.nameCode && values.name === accountLabel(account) ? null : values.name
      const { error } = await save({ companyId, account: { ...values, name, id: account?.id } })
      if (!error) {
        onDone()
        return
      }
      // The gateway hides the 409's reason; here it can only be the name.
      if (isApiError(error) && error.status === 409) {
        setError('name', { type: 'server', message: DUPLICATE_ACCOUNT }, { shouldFocus: true })
        setNotice(null)
        return
      }
      setNotice(applyServerErrors(error, setError, ['name', 'type', 'active']))
    } finally {
      onBusy(false)
    }
  }
  const [submit, saving] = useSingleSubmit(send)
  const onSubmit = handleSubmit((values) => submit(values))

  return (
    <form onSubmit={(event) => void onSubmit(event)} noValidate>
      <FormNotice>{notice && <Alert variant="error">{notice}</Alert>}</FormNotice>
      <div className={styles.grid}>
        <TextField label={t('name')} required maxLength={ACCOUNT_NAME_MAX} autoComplete="off" error={errors.name?.message} {...register('name')} />
        <SelectField label={common('type')} options={TYPE_OPTIONS} error={errors.type?.message} {...register('type')} />
        {account && <CheckboxField label={t('active')} {...register('active')} />}
      </div>
      <Actions>
        <Button variant="secondary" onClick={onDone} disabled={saving}>{common('back')}</Button>
        <Button type="submit" loading={saving} loadingText={common('saving')}>{t('saveAccount')}</Button>
      </Actions>
    </form>
  )
}

/** Sets or corrects the opening balance. It carries no idempotency key: repeating it gives the same result. */
function StartingBalanceForm({ account, companyId, onBusy, onDone }: Omit<FormProps, 'account'> & { account: AccountBalance }) {
  const [today] = useState(() => todayIso())
  const { control, register, handleSubmit, setError, formState: { errors } } = useForm<StartingBalance>({
    resolver: zodResolver(startingBalanceSchema({ today })),
    defaultValues: { amount: account.startingBalance ?? '', date: account.startingDate ?? today },
  })
  const [save] = useSetStartingBalanceMutation()
  const [notice, setNotice] = useState<string | null>(null)

  async function send(body: StartingBalance) {
    onBusy(true)
    try {
      const { error } = await save({ companyId, id: account.id, body })
      if (error) setNotice(applyServerErrors(error, setError, ['amount', 'date']))
      else onDone()
    } finally {
      onBusy(false)
    }
  }
  const [submit, saving] = useSingleSubmit(send)
  const onSubmit = handleSubmit((values) => submit(values))

  return (
    <form onSubmit={(event) => void onSubmit(event)} noValidate>
      <p className={styles.note}><strong>{accountLabel(account)}</strong>. {STARTING_NOTE}</p>
      <FormNotice>{notice && <Alert variant="error">{notice}</Alert>}</FormNotice>
      <div className={styles.grid}>
        <Controller control={control} name="amount" render={({ field, fieldState }) => (
          <MoneyInput label={t('balanceField')} showPrefix={false} required allowEmpty value={field.value} onChange={field.onChange}
            onBlur={field.onBlur} name={field.name} ref={field.ref} error={fieldState.error?.message} />
        )} />
        <TextField label={doc('date')} type="date" required max={today} error={errors.date?.message} {...register('date')} />
      </div>
      <Actions>
        <Button variant="secondary" onClick={onDone} disabled={saving}>{common('back')}</Button>
        <Button type="submit" loading={saving} loadingText={common('saving')}>{t('saveBalance')}</Button>
      </Actions>
    </form>
  )
}
