import { skipToken } from '@reduxjs/toolkit/query'
import { useState, type FormEvent } from 'react'
import { usePermission } from '@/hooks/company/usePermission'
import { CustomerPicker, type PickedCustomer } from '@/components/customers/CustomerPicker'
import { useGetCustomerBalancesQuery } from '@/apis/customers/customersApi'
import { getErrorMessage } from '@/errors/apiError'
import { optionalPhone, REQUIRED } from '@/shared/forms/fieldSchemas'
import { useSingleSubmit } from '@/hooks/common/useSingleSubmit'
import { translator } from '@/shared/i18n'
import { addDays, todayIso } from '@/shared/lib/businessDate'
import { addMoney } from '@/shared/lib/decimal'
import { formatMoney } from '@/shared/lib/money'
import { Actions, Alert, Button, Modal, TextField } from '@/components/ui'
import { alreadyRegistered, CREDIT_TITLE, DUE_BEFORE_TODAY, NEEDS_NAME } from '@/constants/pos'
import { isWalkIn, useNewDebtor } from '@/hooks/pos/useWalkInCustomer'
import styles from './PointOfSale.module.css'

const t = translator('pos')
const common = translator('common')

type Props = {
  companyId: number
  total: string
  creditTermDays: number
  /** Whoever was already chosen in the sale. */
  customer: PickedCustomer | null
  onClose: () => void
  onConfirm: (customer: PickedCustomer, dueDate: string) => void
}

/** Sale on credit: it requires knowing who owes. It shows what they already owed before confirming. */
export function CreditSaleDialog({ companyId, total, creditTermDays, customer, onClose, onConfirm }: Props) {
  const canCreate = usePermission('CUSTOMERS_CREATE')
  const canReadDebt = usePermission('RECEIVABLES_READ')
  const register = useNewDebtor(companyId)
  const [debtor, setDebtor] = useState(customer && !isWalkIn(customer.name) ? customer : null)
  const [isNew, setIsNew] = useState(false)
  const [name, setName] = useState('')
  const [phone, setPhone] = useState('')
  const [dueDate, setDueDate] = useState(() => addDays(todayIso(), creditTermDays))
  const [touched, setTouched] = useState(false)
  const [failure, setFailure] = useState<string | null>(null)
  const { data: balances } = useGetCustomerBalancesQuery(canReadDebt && debtor && !isNew ? { companyId, customerIds: [debtor.id] } : skipToken)
  const owed = isNew ? '0.00' : debtor ? balances?.find((balance) => balance.customerId === debtor.id)?.outstandingBalance : undefined

  const nameError = name.trim() === '' ? REQUIRED : isWalkIn(name) ? NEEDS_NAME : undefined
  const phoneError = optionalPhone.safeParse(phone).error?.issues[0]?.message
  const dueError = dueDate === '' ? REQUIRED : dueDate < todayIso() ? DUE_BEFORE_TODAY : undefined

  const [submit, saving] = useSingleSubmit(async (registering: boolean) => {
    setTouched(true)
    setFailure(null)
    if (dueError || (registering ? nameError || phoneError : !debtor)) return
    if (!registering) return onConfirm(debtor as PickedCustomer, dueDate)
    const fullName = name.trim()
    try {
      const id = await register(fullName, phone.trim())
      if (id === null) return setFailure(alreadyRegistered(fullName))
      onConfirm({ id, name: fullName, taxId: null }, dueDate)
    } catch (error) {
      setFailure(getErrorMessage(error))
    }
  })

  function toggle() {
    setIsNew(!isNew)
    setTouched(false)
    setFailure(null)
  }

  return (
    <Modal open title={CREDIT_TITLE} onClose={onClose} busy={saving}>
      <form noValidate className={styles.fields} onSubmit={(event: FormEvent) => { event.preventDefault(); void submit(isNew) }}>
        {isNew ? (
          <>
            <TextField label={t('name')} required maxLength={200} autoComplete="off" value={name} onChange={(event) => setName(event.target.value)}
              error={touched ? nameError : undefined} />
            <TextField label={t('phone')} type="tel" maxLength={20} autoComplete="off" value={phone} onChange={(event) => setPhone(event.target.value)}
              hint={t('phoneHint')} error={touched ? phoneError : undefined} />
          </>
        ) : (
          <CustomerPicker companyId={companyId} currentName={debtor?.name ?? null} value={debtor?.id ?? ''} error={touched && !debtor ? NEEDS_NAME : undefined}
            onChange={(id, picked) => {
              // `undefined`: they chose again the one that already came from the sale.
              const next = id === '' ? null : picked ?? customer
              setTouched(next !== null && isWalkIn(next.name))
              setDebtor(next && !isWalkIn(next.name) ? next : null)
            }} />
        )}
        {canCreate && <div><Button variant="link" disabled={saving} onClick={toggle}>{isNew ? t('chooseCustomer') : t('newCustomer')}</Button></div>}
        <TextField label={t('payBy')} type="date" required min={todayIso()} value={dueDate} onChange={(event) => setDueDate(event.target.value)}
          error={dueError} />
        <dl className={styles.totals} aria-label={t('debt')}>
          {owed !== undefined && <div><dt>{t('owesNow')}</dt><dd>{formatMoney(owed)}</dd></div>}
          <div><dt>{t('thisSale')}</dt><dd>{formatMoney(total)}</dd></div>
          {owed !== undefined && <div className={styles.total}><dt>{t('willOwe')}</dt><dd>{formatMoney(addMoney(owed, total))}</dd></div>}
        </dl>
        {failure && <Alert variant="error">{failure}</Alert>}
        <Actions>
          <Button variant="secondary" disabled={saving} onClick={onClose}>{common('cancel')}</Button>
          <Button type="submit" loading={saving} loadingText={t('recording')}>{t('confirmCredit')}</Button>
        </Actions>
      </form>
    </Modal>
  )
}
