import { skipToken } from '@reduxjs/toolkit/query'
import { useState } from 'react'
import { useSearchParams } from 'react-router'
import { TABLE_PAGE_SIZE } from '@/constants/pagination'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { accountLabel } from '@/services/shared-ledger/accountLabel'
import type { MoneyAccount } from '@/types/moneyAccounts'
import { useGetMoneyAccountsQuery } from '@/apis/money-accounts/moneyAccountsApi'
import { registeredToast } from '@/services/movements/format'
import { useMovementsAccess } from '@/hooks/access/movementsAccess'
import type { MovementFormValues } from '@/schemas/movements'
import { conceptLabel } from '@/services/movements/labels'
import { MovementsGuard } from '@/components/movements/MovementsGuard'
import { NewMovementModal } from '@/components/movements/NewMovementModal'
import { getErrorMessage, isUncertainWrite } from '@/errors/apiError'
import { Indicators } from '@/components/common/Indicators'
import { ListPanel, ListRowActions } from '@/components/common/ListPanel'
import { Toast } from '@/components/common/Toast'
import { useToast } from '@/hooks/common/useToast'
import { useListQueryParams } from '@/hooks/common/useListQueryParams'
import { locale, translator } from '@/shared/i18n'
import { formatBusinessDate, todayIso } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import { Alert, Button, ConfirmDialog, LinkButton, PageHeader, Panel, Spinner, type Column } from '@/components/ui'
import {
  useDeleteStatementLinesMutation, useGetReconciliationQuery, useGetUnreconciledMovementsQuery, useReconcileLineMutation,
  useReconcileSuggestedMutation, useUndoReconciliationMutation,
} from '@/apis/reconciliation/reconciliationApi'
import { movementText, reconciliationError, signedMoney } from '@/services/reconciliation/format'
import { isTooLong, LINE_STATUSES, type AccountMovement, type AccountPeriod, type StatementLine } from '@/types/reconciliation'
import { ReconcileModal } from '@/components/reconciliation/ReconcileModal'
import styles from '@/components/reconciliation/Reconciliation.module.css'
import { TITLE, IMPORT_LABEL, NOT_INCLUDED, NO_ACCOUNTS, NO_LINES, NOTHING_PENDING, DELETE_LABEL, RANGE_ERROR, TOO_LONG } from '@/constants/reconciliation'

const t = translator('reconciliation')
const common = translator('common')
const doc = translator('documents')
const UNCERTAIN = t('uncertain')
const PENDING_SIZE = 10
const VIEWS = { PENDING: t('view_PENDING'), RECONCILED: t('view_RECONCILED'), ALL: t('view_ALL') } as const
type StatementView = keyof typeof VIEWS

const number = new Intl.NumberFormat(locale)
/** For a singular or plural sentence: `count` chooses it and `n` is what is shown. */
const toCountParams = (count: number) => ({ count, n: number.format(count) })

export function ReconciliationRoute() {
  return <MovementsGuard><ReconciliationPage /></MovementsGuard>
}

/** Chooses the account; without any in the URL, the first active bank. */
function ReconciliationPage() {
  const companyId = useActiveCompanyId() as number
  const [params, setParams] = useSearchParams()
  const { data, error, refetch } = useGetMoneyAccountsQuery({ companyId })
  const accounts = (data ?? []).filter((account) => account.type !== 'CASH')
  const account = accounts.find((account) => account.id === params.get('account'))
    ?? accounts.find((account) => account.active && account.type === 'BANK') ?? accounts.at(0)
  if (account) {
    return (
      <AccountReconciliation key={account.id} companyId={companyId} accountId={account.id} accounts={accounts}
        onAccount={(id) => setParams((current) => {
          const next = new URLSearchParams(current)
          next.set('account', id)
          next.delete('page')
          return next
        })} />
    )
  }
  return (
    <>
      <PageHeader title={TITLE} />
      {data && <Panel><p>{NO_ACCOUNTS}</p><LinkButton to="/movements">{t('goToMovements')}</LinkButton></Panel>}
      {error && !data && (
        <Alert variant="error"><p>{getErrorMessage(error)}</p><Button variant="link" onClick={() => void refetch()}>{common('retry')}</Button></Alert>
      )}
      {!data && !error && <Spinner />}
    </>
  )
}

type Props = {
  companyId: number
  accountId: string
  accounts: readonly MoneyAccount[]
  onAccount: (id: string) => void
}
type ReconciliationDialog = { kind: 'choose' | 'register'; line: StatementLine } | { kind: 'delete' }

function AccountReconciliation({ companyId, accountId, accounts, onAccount }: Props) {
  const { canCreate: canManage } = useMovementsAccess()
  const list = useListQueryParams<never, { status: StatementView }, 'from' | 'to'>({ filters: { status: ['RECONCILED', 'ALL'] }, dates: ['from', 'to'] })
  const today = todayIso()
  const period = { from: list.dates.from ?? `${today.slice(0, 7)}-01`, to: list.dates.to ?? today }
  const rangeError = period.from > period.to ? RANGE_ERROR : isTooLong(period) ? TOO_LONG : null
  const scope: AccountPeriod = { companyId, accountId, ...period }
  const view = list.filters.status ?? 'PENDING'
  const { data, error, isFetching, refetch } = useGetReconciliationQuery(
    rangeError ? skipToken : { ...scope, status: LINE_STATUSES.find((text) => text === view), page: list.page, size: TABLE_PAGE_SIZE },
    // Collections and payments are recorded on other screens.
    { refetchOnMountOrArgChange: true })
  const shown = rangeError ? undefined : data
  const summary = shown?.summary
  const canReconcile = canManage && shown?.included === true

  const [reconcile] = useReconcileLineMutation()
  const [undo] = useUndoReconciliationMutation()
  const [reconcileSuggested, { isLoading: matching }] = useReconcileSuggestedMutation()
  const [deleteLines, { isLoading: deleting }] = useDeleteStatementLinesMutation()
  const [dialog, setDialog] = useState<ReconciliationDialog | null>(null)
  const [busyLine, setBusyLine] = useState<string | null>(null)
  const [problem, setProblem] = useState<string | null>(null)
  const [toast, showToast] = useToast()

  /** `true` if it was applied; if not, it leaves the reason in view. */
  async function runAction(action: Promise<unknown>, done: string): Promise<boolean> {
    setProblem(null)
    try {
      await action
      showToast(done)
      return true
    } catch (error) {
      setProblem(isUncertainWrite(error) ? UNCERTAIN : reconciliationError(error))
      return false
    }
  }
  async function changeLine(line: StatementLine, action: Promise<unknown>, done: string) {
    setBusyLine(line.id)
    await runAction(action, done)
    setBusyLine(null)
  }
  const matchLine = (line: StatementLine, movementId: string) =>
    reconcile({ companyId, accountId, lineId: line.id, movementIds: [movementId] }).unwrap()

  async function onRegistered(line: StatementLine, movementNumber: string, movementId: string) {
    // With another amount or in another account it does not reconcile: the movement is recorded and the line stays pending.
    if (!await runAction(matchLine(line, movementId), t('recordedAndReconciled', { number: movementNumber }))) showToast(registeredToast(movementNumber))
  }
  async function confirmDelete() {
    setProblem(null)
    try {
      const { count } = await deleteLines(scope).unwrap()
      showToast(t('deleted', toCountParams(count)))
    } catch (error) {
      setProblem(isUncertainWrite(error) ? UNCERTAIN : reconciliationError(error))
    }
    setDialog(null)
  }

  const columns: Column<StatementLine>[] = [
    { key: 'date', header: doc('date'), render: (line) => formatBusinessDate(line.date) },
    { key: 'description', header: t('bankLine'), render: (line) => (
      <div className={styles.description}>{line.description}{line.reference && <small>{line.reference}</small>}</div>
    ) },
    { key: 'amount', header: t('amount'), align: 'end', render: (line) => <span className={styles.nowrap}>{signedMoney(line.amount)}</span> },
    { key: 'match', header: t('movement'), render: (line) => <LineMatch line={line} /> },
  ]
  const renderLineActions = (statementLine: StatementLine) => (
    <ListRowActions>
      {statementLine.movements.length > 0 && canManage && (
        <Button variant="secondary" loading={busyLine === statementLine.id} loadingText={t('undoing')} disabled={busyLine !== null}
          onClick={() => void changeLine(statementLine, undo({ companyId, accountId, lineId: statementLine.id }).unwrap(), t('undone'))}>{t('undo')}</Button>
      )}
      {statementLine.movements.length === 0 && canReconcile && (
        <>
          <Button variant="secondary" disabled={busyLine !== null} onClick={() => setDialog({ kind: 'choose', line: statementLine })}>
            {statementLine.suggestion ? t('chooseOther') : t('find')}
          </Button>
          {statementLine.suggestion && (
            <Button loading={busyLine === statementLine.id} loadingText={t('reconciling')} disabled={busyLine !== null}
              onClick={() => statementLine.suggestion && void changeLine(statementLine, matchLine(statementLine, statementLine.suggestion.id), t('lineReconciled'))}>{t('reconcile')}</Button>
          )}
        </>
      )}
    </ListRowActions>
  )
  const noLines = summary?.lines === 0

  return (
    <>
      <PageHeader title={TITLE} description={t('pageDescription')}
        actions={(
          <>
            <LinkButton to="/movements">{t('movementsLink')}</LinkButton>
            {canReconcile && <LinkButton variant={noLines ? 'primary' : 'secondary'} to={`/movements/reconciliation/import?account=${accountId}`}>{IMPORT_LABEL}</LinkButton>}
            {canReconcile && summary && summary.suggestedLines > 0 && (
              <Button loading={matching} loadingText={t('reconciling')}
                onClick={() => void runAction(reconcileSuggested(scope).unwrap(), t('matchesReconciled'))}>
                {t('reconcileMatches', toCountParams(summary.suggestedLines))}
              </Button>
            )}
          </>
        )} />
      {shown?.included === false && <div className={styles.notice}><Alert variant="info">{NOT_INCLUDED}</Alert></div>}
      <Indicators items={[
        { label: t('linesToReconcile'), value: summary && !noLines ? number.format(summary.pendingLines) : undefined },
        { label: t('movementsToReconcile'), value: summary && number.format(summary.pendingMovements) },
        { label: t('bankNet'), value: summary && !noLines ? formatMoney(summary.statementNet) : undefined },
        { label: t('recordedNet'), value: summary && formatMoney(summary.movementsNet) },
        { label: t('difference'), value: summary && !noLines ? formatMoney(summary.difference) : undefined },
      ]} />
      {problem && <div className={styles.notice}><Alert variant="error">{problem}</Alert></div>}
      <ListPanel
        caption={t('statementLines')}
        filter={[
          { label: doc('account'), value: accountId, onChange: onAccount, options: accounts.map((account) => ({ value: account.id, label: accountLabel(account) })) },
          {
            label: doc('status'), value: view, options: Object.entries(VIEWS).map(([value, label]) => ({ value, label })),
            onChange: (value) => list.setFilter('status', value === 'PENDING' ? undefined : value as StatementView),
          },
        ]}
        extraFilters={(
          <>
            <label>{common('from')} <input type="date" value={period.from} max={period.to} onChange={(event) => list.setDate('from', event.target.value || undefined)} /></label>
            <label>{common('to')} <input type="date" value={period.to} min={period.from} onChange={(event) => list.setDate('to', event.target.value || undefined)} /></label>
          </>
        )}
        filterError={rangeError}
        columns={columns}
        rowKey={(line) => line.id}
        actions={canManage ? renderLineActions : undefined}
        data={shown}
        showTotal
        noun={t('lineNoun')}
        loading={isFetching}
        errorMessage={error ? getErrorMessage(error) : null}
        onRetry={() => void refetch()}
        onPageChange={list.setPage}
        emptyText={noLines ? NO_LINES : NOTHING_PENDING}
        noResultsText={noLines ? NO_LINES : t('noneReconciled')}
        filtered={view === 'RECONCILED'}
        footerAction={canManage && summary && summary.pendingLines > 0 && (
          <Button variant="link" onClick={() => setDialog({ kind: 'delete' })}>{DELETE_LABEL}</Button>
        )}
      />
      {/* Without a bank statement, all the movements would be missing at the bank: it says nothing. */}
      {summary && !noLines && summary.pendingMovements > 0 && <PendingMovements key={`${period.from}-${period.to}`} scope={scope} />}
      <ReconcileModal companyId={companyId} accountId={accountId} line={dialog?.kind === 'choose' ? dialog.line : null} onClose={() => setDialog(null)}
        onReconciled={() => { setDialog(null); setProblem(null); showToast(t('lineReconciled')) }} onRegister={(line) => setDialog({ kind: 'register', line })} />
      <NewMovementModal open={dialog?.kind === 'register'} onClose={() => setDialog(null)}
        initial={dialog?.kind === 'register' ? movementFrom(dialog.line, accountId) : undefined}
        onRegistered={(movementNumber, id) => { if (dialog?.kind === 'register') void onRegistered(dialog.line, movementNumber, id) }} />
      <ConfirmDialog open={dialog?.kind === 'delete'} title={DELETE_LABEL} danger confirmLabel={common('delete')} loading={deleting}
        description={t('deleteText', {
          ...toCountParams(summary?.pendingLines ?? 0), from: formatBusinessDate(period.from), to: formatBusinessDate(period.to),
        })}
        onConfirm={() => void confirmDelete()} onCancel={() => setDialog(null)} />
      <Toast {...toast} />
    </>
  )
}

/** What the bank already says; the person completes the category. */
function movementFrom(line: StatementLine, accountId: string): Partial<MovementFormValues> {
  const expense = line.amount.startsWith('-')
  return {
    type: expense ? 'EXPENSE' : 'INCOME', category: expense ? 'BANK_FEES' : 'BANK_INTEREST', date: line.date,
    concept: line.description, account: accountId, amount: line.amount.replace('-', ''), method: 'TRANSFER',
    // It is required with a transfer; not all banks give it.
    reference: line.reference ?? t('statementOf', { date: formatBusinessDate(line.date) }),
  }
}

function LineMatch({ line: { movements, suggestion, reconciledBy } }: { line: StatementLine }) {
  if (movements.length > 0) {
    return (
      <div className={styles.match}>
        {movements.map((movement) => <p key={movement.id}>{movementText(movement)}</p>)}
        <small>{t('reconciledBy', { name: reconciledBy ?? '' })}</small>
      </div>
    )
  }
  if (!suggestion) return <span className={styles.muted}>{t('noMatch')}</span>
  return <div className={styles.match}>{movementText(suggestion)}<small>{t('suggested')}</small></div>
}

const MOVEMENT_COLUMNS: readonly Column<AccountMovement>[] = [
  { key: 'number', header: doc('reference'), render: (movement) => <span className={styles.nowrap}>{movement.number}</span> },
  { key: 'date', header: doc('date'), render: (movement) => formatBusinessDate(movement.date) },
  { key: 'concept', header: doc('concept'), render: (movement) => <div className={styles.description}>{conceptLabel(movement)}{movement.party && <small>{movement.party}</small>}</div> },
  { key: 'amount', header: t('amount'), align: 'end', render: (movement) => <span className={styles.nowrap}>{signedMoney(movement.amount)}</span> },
]

function PendingMovements({ scope }: { scope: AccountPeriod }) {
  const [page, setPage] = useState(0)
  const { data, error, isFetching, refetch } = useGetUnreconciledMovementsQuery({ ...scope, page, size: PENDING_SIZE })
  return (
    <section className={styles.section} aria-label={t('unreconciled')}>
      <h2>{t('unreconciledTitle')}</h2>
      <ListPanel caption={t('unreconciled')} filter={[]}
        note={t('unreconciledNote')}
        columns={MOVEMENT_COLUMNS} rowKey={(movement) => movement.id} data={data} showTotal
        noun={t('noun')} loading={isFetching} errorMessage={error ? getErrorMessage(error) : null} onRetry={() => void refetch()}
        onPageChange={setPage} emptyText={NOTHING_PENDING} noResultsText={NOTHING_PENDING} filtered={false} />
    </section>
  )
}
