import { zodResolver } from '@hookform/resolvers/zod'
import { useState } from 'react'
import { useForm } from 'react-hook-form'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { getErrorMessage, isApiError } from '@/shared/api'
import { FormNotice } from '@/shared/components/FormNotice'
import { applyServerErrors } from '@/shared/forms/applyServerErrors'
import { useSingleSubmit } from '@/shared/hooks/useSingleSubmit'
import { Actions, Alert, Button, CheckboxField, Modal, SelectField, Spinner, TextField } from '@/shared/ui'
import { useGetMoneyAccountsQuery, useSaveMoneyAccountMutation } from './api/movementsApi'
import { ACCOUNT_NAME_MAX, accountSchema, type AccountFormValues } from './model/schemas'
import { ACCOUNT_TYPE_LABELS, MONEY_ACCOUNT_TYPES, type MoneyAccount } from './model/types'
import styles from './Movements.module.css'

export const ACCOUNTS_TITLE = 'Cuentas de dinero'
export const ACCOUNTS_NOTE = 'Cajas, bancos y tarjetas por liquidar. Una cuenta no se borra: al desactivarla deja de ofrecerse en los movimientos nuevos.'
export const ADD_ACCOUNT = '+ Nueva cuenta'
export const DUPLICATE_ACCOUNT = 'Ya existe una cuenta con ese nombre'

const TYPE_OPTIONS = MONEY_ACCOUNT_TYPES.map((value) => ({ value, label: ACCOUNT_TYPE_LABELS[value] }))

/** Catálogo de cuentas de la empresa. Requiere `FINANCE_MANAGE`: quien lo abre ya lo comprobó. */
export function AccountsModal({ open, onClose }: { open: boolean; onClose: () => void }) {
  const [busy, setBusy] = useState(false)
  return (
    <Modal open={open} title={ACCOUNTS_TITLE} onClose={onClose} busy={busy} className={styles.formModal}>
      {open && <Accounts onBusy={setBusy} />}
    </Modal>
  )
}

function Accounts({ onBusy }: { onBusy: (busy: boolean) => void }) {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { data, error, isFetching, refetch } = useGetMoneyAccountsQuery({ companyId })
  /** `'new'`, la cuenta que se edita o `null` (la lista). */
  const [editing, setEditing] = useState<MoneyAccount | 'new' | null>(null)

  if (editing) {
    return <AccountForm account={editing === 'new' ? undefined : editing} companyId={companyId} onBusy={onBusy} onDone={() => setEditing(null)} />
  }
  if (!data) {
    return error && !isFetching
      ? (
        <Alert variant="error">
          <p>{getErrorMessage(error)}</p>
          <Button variant="link" onClick={() => void refetch()}>Reintentar</Button>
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
              <strong>{account.name}</strong>
              <small>{ACCOUNT_TYPE_LABELS[account.type]}{!account.active && ' · Inactiva'}</small>
            </span>
            <Button variant="secondary" onClick={() => setEditing(account)} aria-label={`Editar ${account.name}`}>Editar</Button>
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
    defaultValues: { name: account?.name ?? '', type: account?.type ?? 'BANK', active: account?.active ?? true },
  })
  const [save] = useSaveMoneyAccountMutation()
  const [notice, setNotice] = useState<string | null>(null)

  async function send(values: AccountFormValues) {
    onBusy(true)
    try {
      const { error } = await save({ companyId, account: { ...values, id: account?.id } })
      if (!error) {
        onDone()
        return
      }
      // El gateway oculta el motivo del 409; aquí solo puede ser el nombre.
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
        <TextField label="Nombre" required maxLength={ACCOUNT_NAME_MAX} autoComplete="off" error={errors.name?.message} {...register('name')} />
        <SelectField label="Tipo" options={TYPE_OPTIONS} error={errors.type?.message} {...register('type')} />
        {account && <CheckboxField label="Activa" {...register('active')} />}
      </div>
      <Actions>
        <Button variant="secondary" onClick={onDone} disabled={saving}>Volver</Button>
        <Button type="submit" loading={saving} loadingText="Guardando…">Guardar cuenta</Button>
      </Actions>
    </form>
  )
}
