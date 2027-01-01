import { useEffect, useState } from 'react'
import { FormNotice } from '@/components/common/FormNotice'
import { conceptLabel } from '@/services/movements/labels'
import { getErrorMessage } from '@/errors/apiError'
import { addDays, formatBusinessDate } from '@/shared/lib/businessDate'
import { fromCents, signedCents } from '@/shared/lib/decimal'
import { Actions, Alert, Button, Modal, Spinner } from '@/components/ui'
import { useGetUnreconciledMovementsQuery, useReconcileLineMutation } from '@/apis/reconciliation/reconciliationApi'
import { StrongText } from '@/components/common/StrongText'
import { translator } from '@/shared/i18n'
import { reconciliationError, signedMoney } from '@/services/reconciliation/format'
import type { AccountMovement, StatementLine } from '@/types/reconciliation'
import styles from './Reconciliation.module.css'
import { CHOOSE_TITLE, REGISTER_LABEL, NO_MOVEMENTS, MORE_MOVEMENTS } from '@/constants/reconciliation'

const t = translator('reconciliation')
const common = translator('common')
/** Around the bank's date. */
const DAYS_BEFORE = 60
const DAYS_AFTER = 15
const SHOWN = 100
const SEARCH_MAX = 100
const SEARCH_DELAY_MS = 400

type Props = {
  companyId: number
  accountId: string
  /** `null` = closed. */
  line: StatementLine | null
  onClose: () => void
  onReconciled: () => void
  /** The movement is not recorded yet. */
  onRegister: (line: StatementLine) => void
}

/** Choose one or several movements that add up to the line's amount: a deposit may group several collections. */
export function ReconcileModal({ line, onClose, ...rest }: Props) {
  const [busy, setBusy] = useState(false)
  return (
    <Modal open={line !== null} title={CHOOSE_TITLE} onClose={onClose} busy={busy} wide>
      {line && <ChooseMovements key={line.id} line={line} onClose={onClose} onBusy={setBusy} {...rest} />}
    </Modal>
  )
}

function ChooseMovements({ companyId, accountId, line, onClose, onReconciled, onRegister, onBusy }:
  Omit<Props, 'line'> & { line: StatementLine; onBusy: (busy: boolean) => void }) {
  const [text, setText] = useState('')
  const [search, setSearch] = useState('')
  const [chosen, setChosen] = useState<readonly AccountMovement[]>([])
  const [problem, setProblem] = useState<string | null>(null)
  const [reconcile, { isLoading: saving }] = useReconcileLineMutation()
  const { data, error, refetch } = useGetUnreconciledMovementsQuery({
    companyId, accountId, from: addDays(line.date, -DAYS_BEFORE), to: addDays(line.date, DAYS_AFTER), search, page: 0, size: SHOWN,
  }, { refetchOnMountOrArgChange: true })

  useEffect(() => {
    const id = setTimeout(() => setSearch(text.trim()), SEARCH_DELAY_MS)
    return () => clearTimeout(id)
  }, [text])

  const target = signedCents(line.amount)
  const total = chosen.reduce((sum, movement) => sum + signedCents(movement.amount), 0n)
  const isChosen = (id: string) => chosen.some((movement) => movement.id === id)
  // What was chosen stays in view even if the search no longer includes it. First, the ones with the same amount.
  const shown = [...chosen.filter((movement) => !data?.items.some((selectedMovement) => selectedMovement.id === movement.id)), ...data?.items ?? []]
    .sort((left, right) => Number(signedCents(right.amount) === target) - Number(signedCents(left.amount) === target))

  async function save() {
    setProblem(null)
    onBusy(true)
    try {
      await reconcile({ companyId, accountId, lineId: line.id, movementIds: chosen.map((movement) => movement.id) }).unwrap()
      onReconciled()
    } catch (error) {
      setProblem(reconciliationError(error))
    } finally {
      onBusy(false)
    }
  }

  return (
    <>
      <p className={styles.chosenLine}>
        {formatBusinessDate(line.date)} · {line.description}{line.reference && ` · ${line.reference}`} · <strong>{signedMoney(line.amount)}</strong>
      </p>
      <input type="search" className={styles.search} aria-label={t('find')} placeholder={t('searchPlaceholder')}
        maxLength={SEARCH_MAX} value={text} onChange={(event) => setText(event.target.value)} />
      <FormNotice>
        {problem && <Alert variant="error">{problem}</Alert>}
        {error && !data && (
          <Alert variant="error">
            <p>{getErrorMessage(error)}</p>
            <Button variant="link" onClick={() => void refetch()}>{common('retry')}</Button>
          </Alert>
        )}
      </FormNotice>
      {!data && !error && <Spinner />}
      {data && shown.length === 0 && <p role="status">{NO_MOVEMENTS}</p>}
      {shown.length > 0 && (
        <ul className={styles.options} aria-label={t('unreconciled')}>
          {shown.map((movement) => (
            <li key={movement.id}>
              <label>
                <input type="checkbox" checked={isChosen(movement.id)} disabled={saving}
                  onChange={() => setChosen(isChosen(movement.id) ? chosen.filter((selectedMovement) => selectedMovement.id !== movement.id) : [...chosen, movement])} />
                <span>
                  <strong>{movement.number}</strong> · {conceptLabel(movement)}
                  <small>{[formatBusinessDate(movement.date), movement.party, movement.reference].filter(Boolean).join(' · ')}</small>
                </span>
                <span className={styles.amount}>{signedMoney(movement.amount)}</span>
              </label>
            </li>
          ))}
        </ul>
      )}
      {data && data.totalElements > data.items.length && <p className={styles.hint}>{MORE_MOVEMENTS}</p>}
      <p className={styles.total} aria-live="polite">
        <StrongText>
          {t(chosen.length > 0 && total !== target ? 'chosenDifference' : 'chosen', {
            amount: chosen.length === 0 ? '—' : signedMoney(fromCents(total)), difference: signedMoney(fromCents(target - total)),
          })}
        </StrongText>
      </p>
      <Actions>
        <Button variant="secondary" disabled={saving} onClick={onClose}>{common('cancel')}</Button>
        <Button variant="secondary" disabled={saving} onClick={() => onRegister(line)}>{REGISTER_LABEL}</Button>
        <Button loading={saving} loadingText={t('reconciling')} disabled={chosen.length === 0 || total !== target}
          onClick={() => void save()}>{t('reconcile')}</Button>
      </Actions>
    </>
  )
}
