import { skipToken } from '@reduxjs/toolkit/query'
import { useState } from 'react'
import { useSearchParams } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { useGetMoneyAccountsQuery } from '@/features/movements/api/movementsApi'
import { registeredToast } from '@/features/movements/model/format'
import { useMovementsAccess } from '@/features/movements/model/movementsAccess'
import type { MovementFormValues } from '@/features/movements/model/schemas'
import { MovementsGuard } from '@/features/movements/MovementsGuard'
import { NewMovementModal } from '@/features/movements/NewMovementModal'
import { getErrorMessage, isUncertainWrite } from '@/shared/api'
import { Indicators } from '@/shared/components/Indicators'
import { ListPanel, ListRowActions } from '@/shared/components/ListPanel'
import { useToast } from '@/shared/components/Toast'
import { useListQueryParams } from '@/shared/hooks/useListQueryParams'
import { formatBusinessDate, todayIso } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import { Alert, Button, ConfirmDialog, LinkButton, PageHeader, Panel, Spinner, type Column } from '@/shared/ui'
import {
  useDeleteStatementLinesMutation, useGetReconciliationQuery, useGetUnreconciledMovementsQuery, useReconcileLineMutation,
  useReconcileSuggestedMutation, useUndoReconciliationMutation,
} from './api/reconciliationApi'
import { movementText, reconciliationError, signedMoney } from './model/format'
import { isTooLong, LINE_STATUSES, type AccountMovement, type AccountPeriod, type StatementLine } from './model/types'
import { ReconcileModal } from './ReconcileModal'
import styles from './Reconciliation.module.css'

export const TITLE = 'Conciliación bancaria'
export const IMPORT_LABEL = 'Importar estado de cuenta'
export const NOT_INCLUDED = 'La conciliación bancaria está incluida en el plan Pro. Puedes consultar lo que ya conciliaste.'
export const NO_ACCOUNTS = 'Para conciliar necesitas una cuenta de tipo Banco o Tarjetas. Créala en Ingresos y egresos, en «Cuentas».'
export const NO_LINES = 'No hay líneas del banco en este período. Importa el estado de cuenta de la cuenta.'
export const NOTHING_PENDING = 'No queda nada por conciliar en este período.'
export const DELETE_LABEL = 'Eliminar líneas sin conciliar'
export const RANGE_ERROR = 'La fecha "Desde" debe ser anterior o igual a "Hasta".'
export const TOO_LONG = 'El período no puede superar 3 meses.'
const UNCERTAIN = 'La conexión tardó demasiado. Actualizamos la lista: comprueba si el cambio se aplicó.'
const PAGE_SIZE = 20
const PENDING_SIZE = 10
const VIEWS = { PENDING: 'Por conciliar', RECONCILED: 'Conciliadas', ALL: 'Todas' } as const
type View = keyof typeof VIEWS

const number = new Intl.NumberFormat('es-DO')
const lines = (n: number) => `${number.format(n)} ${n === 1 ? 'línea' : 'líneas'}`

export function ReconciliationRoute() {
  return <MovementsGuard><ReconciliationPage /></MovementsGuard>
}

/** Elige la cuenta; sin ninguna en la URL, el primer banco activo. */
function ReconciliationPage() {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const [params, setParams] = useSearchParams()
  const { data, error, refetch } = useGetMoneyAccountsQuery({ companyId })
  const accounts = (data ?? []).filter((a) => a.type !== 'CASH')
  const account = accounts.find((a) => a.id === params.get('account'))
    ?? accounts.find((a) => a.active && a.type === 'BANK') ?? accounts.at(0)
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
      {data && <Panel><p>{NO_ACCOUNTS}</p><LinkButton to="/movements">Ir a Ingresos y egresos</LinkButton></Panel>}
      {error && !data && (
        <Alert variant="error"><p>{getErrorMessage(error)}</p><Button variant="link" onClick={() => void refetch()}>Reintentar</Button></Alert>
      )}
      {!data && !error && <Spinner />}
    </>
  )
}

type Props = {
  companyId: number
  accountId: string
  accounts: readonly { id: string; name: string }[]
  onAccount: (id: string) => void
}
type Dialog = { kind: 'choose' | 'register'; line: StatementLine } | { kind: 'delete' }

function AccountReconciliation({ companyId, accountId, accounts, onAccount }: Props) {
  const { canCreate: canManage } = useMovementsAccess()
  const list = useListQueryParams<never, { status: View }, 'from' | 'to'>({ filters: { status: ['RECONCILED', 'ALL'] }, dates: ['from', 'to'] })
  const today = todayIso()
  const period = { from: list.dates.from ?? `${today.slice(0, 7)}-01`, to: list.dates.to ?? today }
  const rangeError = period.from > period.to ? RANGE_ERROR : isTooLong(period) ? TOO_LONG : null
  const scope: AccountPeriod = { companyId, accountId, ...period }
  const view = list.filters.status ?? 'PENDING'
  const { data, error, isFetching, refetch } = useGetReconciliationQuery(
    rangeError ? skipToken : { ...scope, status: LINE_STATUSES.find((s) => s === view), page: list.page, size: PAGE_SIZE },
    // Los cobros y pagos se registran en otras pantallas.
    { refetchOnMountOrArgChange: true })
  const shown = rangeError ? undefined : data
  const summary = shown?.summary
  const canReconcile = canManage && shown?.included === true

  const [reconcile] = useReconcileLineMutation()
  const [undo] = useUndoReconciliationMutation()
  const [reconcileSuggested, { isLoading: matching }] = useReconcileSuggestedMutation()
  const [deleteLines, { isLoading: deleting }] = useDeleteStatementLinesMutation()
  const [dialog, setDialog] = useState<Dialog | null>(null)
  const [busyLine, setBusyLine] = useState<string | null>(null)
  const [problem, setProblem] = useState<string | null>(null)
  const [toast, showToast] = useToast()

  /** `true` si se aplicó; si no, deja el motivo a la vista. */
  async function run(action: Promise<unknown>, done: string): Promise<boolean> {
    setProblem(null)
    try {
      await action
      showToast(done)
      return true
    } catch (e) {
      setProblem(isUncertainWrite(e) ? UNCERTAIN : reconciliationError(e))
      return false
    }
  }
  async function change(line: StatementLine, action: Promise<unknown>, done: string) {
    setBusyLine(line.id)
    await run(action, done)
    setBusyLine(null)
  }
  const match = (line: StatementLine, movementId: string) =>
    reconcile({ companyId, accountId, lineId: line.id, movementIds: [movementId] }).unwrap()

  async function onRegistered(line: StatementLine, movementNumber: string, movementId: string) {
    // Con otro importe o en otra cuenta no concilia: el movimiento queda registrado y la línea, pendiente.
    if (!await run(match(line, movementId), `Movimiento ${movementNumber} registrado y conciliado`)) showToast(registeredToast(movementNumber))
  }
  async function confirmDelete() {
    setProblem(null)
    try {
      const { count } = await deleteLines(scope).unwrap()
      showToast(count === 1 ? 'Se eliminó 1 línea' : `Se eliminaron ${lines(count)}`)
    } catch (e) {
      setProblem(isUncertainWrite(e) ? UNCERTAIN : reconciliationError(e))
    }
    setDialog(null)
  }

  const columns: Column<StatementLine>[] = [
    { key: 'date', header: 'Fecha', render: (l) => formatBusinessDate(l.date) },
    { key: 'description', header: 'Línea del banco', render: (l) => (
      <div className={styles.description}>{l.description}{l.reference && <small>{l.reference}</small>}</div>
    ) },
    { key: 'amount', header: 'Importe', align: 'end', render: (l) => <span className={styles.nowrap}>{signedMoney(l.amount)}</span> },
    { key: 'match', header: 'Movimiento', render: (l) => <Match line={l} /> },
  ]
  const actions = (l: StatementLine) => (
    <ListRowActions>
      {l.movements.length > 0 && canManage && (
        <Button variant="secondary" loading={busyLine === l.id} loadingText="Deshaciendo…" disabled={busyLine !== null}
          onClick={() => void change(l, undo({ companyId, accountId, lineId: l.id }).unwrap(), 'Conciliación deshecha')}>Deshacer</Button>
      )}
      {l.movements.length === 0 && canReconcile && (
        <>
          <Button variant="secondary" disabled={busyLine !== null} onClick={() => setDialog({ kind: 'choose', line: l })}>
            {l.suggestion ? 'Elegir otro' : 'Buscar movimiento'}
          </Button>
          {l.suggestion && (
            <Button loading={busyLine === l.id} loadingText="Conciliando…" disabled={busyLine !== null}
              onClick={() => l.suggestion && void change(l, match(l, l.suggestion.id), 'Línea conciliada')}>Conciliar</Button>
          )}
        </>
      )}
    </ListRowActions>
  )
  const noLines = summary?.lines === 0

  return (
    <>
      <PageHeader title={TITLE} description="Compara el estado de cuenta del banco con tus ingresos y egresos registrados."
        actions={(
          <>
            <LinkButton to="/movements">Ingresos y egresos</LinkButton>
            {canReconcile && <LinkButton variant={noLines ? 'primary' : 'secondary'} to={`/movements/reconciliation/import?account=${accountId}`}>{IMPORT_LABEL}</LinkButton>}
            {canReconcile && summary && summary.suggestedLines > 0 && (
              <Button loading={matching} loadingText="Conciliando…"
                onClick={() => void run(reconcileSuggested(scope).unwrap(), 'Coincidencias conciliadas')}>
                Conciliar {number.format(summary.suggestedLines)} {summary.suggestedLines === 1 ? 'coincidencia' : 'coincidencias'}
              </Button>
            )}
          </>
        )} />
      {shown?.included === false && <div className={styles.notice}><Alert variant="info">{NOT_INCLUDED}</Alert></div>}
      <Indicators items={[
        { label: 'Líneas por conciliar', value: summary && !noLines ? number.format(summary.pendingLines) : undefined },
        { label: 'Movimientos por conciliar', value: summary && number.format(summary.pendingMovements) },
        { label: 'Neto según el banco', value: summary && !noLines ? formatMoney(summary.statementNet) : undefined },
        { label: 'Neto según tus registros', value: summary && formatMoney(summary.movementsNet) },
        { label: 'Diferencia', value: summary && !noLines ? formatMoney(summary.difference) : undefined },
      ]} />
      {problem && <div className={styles.notice}><Alert variant="error">{problem}</Alert></div>}
      <ListPanel
        caption="Líneas del estado de cuenta"
        filter={[
          { label: 'Cuenta', value: accountId, onChange: onAccount, options: accounts.map((a) => ({ value: a.id, label: a.name })) },
          {
            label: 'Estado', value: view, options: Object.entries(VIEWS).map(([value, label]) => ({ value, label })),
            onChange: (value) => list.setFilter('status', value === 'PENDING' ? undefined : value as View),
          },
        ]}
        extraFilters={(
          <>
            <label>Desde <input type="date" value={period.from} max={period.to} onChange={(event) => list.setDate('from', event.target.value || undefined)} /></label>
            <label>Hasta <input type="date" value={period.to} min={period.from} onChange={(event) => list.setDate('to', event.target.value || undefined)} /></label>
          </>
        )}
        filterError={rangeError}
        columns={columns}
        rowKey={(l) => l.id}
        actions={canManage ? actions : undefined}
        data={shown}
        showTotal
        noun="líneas"
        loading={isFetching}
        errorMessage={error ? getErrorMessage(error) : null}
        onRetry={() => void refetch()}
        onPageChange={list.setPage}
        emptyText={noLines ? NO_LINES : NOTHING_PENDING}
        noResultsText={noLines ? NO_LINES : 'No hay líneas conciliadas en este período.'}
        filtered={view === 'RECONCILED'}
        footerAction={canManage && summary && summary.pendingLines > 0 && (
          <Button variant="link" onClick={() => setDialog({ kind: 'delete' })}>{DELETE_LABEL}</Button>
        )}
      />
      {/* Sin estado de cuenta, todos los movimientos faltarían en el banco: no dice nada. */}
      {summary && !noLines && summary.pendingMovements > 0 && <PendingMovements key={`${period.from}-${period.to}`} scope={scope} />}
      <ReconcileModal companyId={companyId} accountId={accountId} line={dialog?.kind === 'choose' ? dialog.line : null} onClose={() => setDialog(null)}
        onReconciled={() => { setDialog(null); setProblem(null); showToast('Línea conciliada') }} onRegister={(line) => setDialog({ kind: 'register', line })} />
      <NewMovementModal open={dialog?.kind === 'register'} onClose={() => setDialog(null)}
        initial={dialog?.kind === 'register' ? movementFrom(dialog.line, accountId) : undefined}
        onRegistered={(movementNumber, id) => { if (dialog?.kind === 'register') void onRegistered(dialog.line, movementNumber, id) }} />
      <ConfirmDialog open={dialog?.kind === 'delete'} title={DELETE_LABEL} danger confirmLabel="Eliminar" loading={deleting}
        description={`Se eliminarán ${summary ? lines(summary.pendingLines) : 'las líneas'} del banco sin conciliar entre el ${formatBusinessDate(period.from)} y el ${formatBusinessDate(period.to)}. `
          + 'Úsalo si importaste el archivo equivocado: podrás importarlas de nuevo. Tus movimientos no cambian.'}
        onConfirm={() => void confirmDelete()} onCancel={() => setDialog(null)} />
      {toast}
    </>
  )
}

/** Lo que el banco ya dice; la persona completa la categoría. */
function movementFrom(line: StatementLine, accountId: string): Partial<MovementFormValues> {
  const expense = line.amount.startsWith('-')
  return {
    type: expense ? 'EXPENSE' : 'INCOME', category: expense ? 'Comisiones bancarias' : 'Intereses bancarios', date: line.date,
    concept: line.description, account: accountId, amount: line.amount.replace('-', ''), method: 'TRANSFER',
    // Es obligatoria con una transferencia; no todos los bancos la dan.
    reference: line.reference ?? `Estado de cuenta ${formatBusinessDate(line.date)}`,
  }
}

function Match({ line: { movements, suggestion, reconciledBy } }: { line: StatementLine }) {
  if (movements.length > 0) {
    return (
      <div className={styles.match}>
        {movements.map((m) => <p key={m.id}>{movementText(m)}</p>)}
        <small>Conciliada por {reconciledBy}</small>
      </div>
    )
  }
  if (!suggestion) return <span className={styles.muted}>Sin coincidencia</span>
  return <div className={styles.match}>{movementText(suggestion)}<small>Coincidencia propuesta</small></div>
}

const MOVEMENT_COLUMNS: readonly Column<AccountMovement>[] = [
  { key: 'number', header: 'Referencia', render: (m) => <span className={styles.nowrap}>{m.number}</span> },
  { key: 'date', header: 'Fecha', render: (m) => formatBusinessDate(m.date) },
  { key: 'concept', header: 'Concepto', render: (m) => <div className={styles.description}>{m.concept}{m.party && <small>{m.party}</small>}</div> },
  { key: 'amount', header: 'Importe', align: 'end', render: (m) => <span className={styles.nowrap}>{signedMoney(m.amount)}</span> },
]

function PendingMovements({ scope }: { scope: AccountPeriod }) {
  const [page, setPage] = useState(0)
  const { data, error, isFetching, refetch } = useGetUnreconciledMovementsQuery({ ...scope, page, size: PENDING_SIZE })
  return (
    <section className={styles.section} aria-label="Movimientos sin conciliar">
      <h2>Movimientos registrados sin conciliar</h2>
      <ListPanel caption="Movimientos sin conciliar" filter={[]}
        note="Si el banco no los trae, pueden llegar en el próximo estado de cuenta, como un cheque sin cobrar, o estar registrados por error."
        columns={MOVEMENT_COLUMNS} rowKey={(m) => m.id} data={data} showTotal
        noun="movimientos" loading={isFetching} errorMessage={error ? getErrorMessage(error) : null} onRetry={() => void refetch()}
        onPageChange={setPage} emptyText={NOTHING_PENDING} noResultsText={NOTHING_PENDING} filtered={false} />
    </section>
  )
}
