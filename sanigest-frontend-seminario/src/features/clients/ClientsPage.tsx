import { useState, type ReactNode } from 'react'
import { Link, useNavigate } from 'react-router'
import { useAppDispatch } from '@/shared/hooks/useAppDispatch'
import { selectCompany } from '@/features/company/lastCompany'
import { useGetPurchasesIt1Query, useGetSalesIt1Query } from '@/features/reports/api/it1Api'
import { useGetMonthClosingQuery } from '@/features/reports/api/monthClosingApi'
import { useGetReport606Query } from '@/features/reports/api/report606Api'
import { useGetReport607Query } from '@/features/reports/api/salesTaxReportsApi'
import { useGetTaxFilingsQuery } from '@/features/reports/api/taxFilingsApi'
import { MARK_FILED } from '@/features/reports/model/texts'
import { MarkFiledDialog } from '@/features/reports/MarkFiledDialog'
import { calculateIt1, entriesFormValues, entriesOf, type It1 } from '@/features/reports/model/it1'
import { endOfMonth, monthLabel } from '@/features/reports/model/monthClosing'
import { filingState, FORM_LABELS, FORM_PATHS, formDueDate, TAX_FORMS, type FilingState, type TaxForm } from '@/features/reports/model/taxFilings'
import { useReportMonth } from '@/features/reports/model/useReportMonth'
import { MonthPicker } from '@/features/reports/TaxReport'
import { useGetMyCompaniesQuery, useGetMyInvitationsQuery } from '@/features/session/sessionApi'
import { translator } from '@/shared/i18n'
import { formatBusinessDate, todayIso } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import type { MyCompanyBody } from '@/shared/types/session'
import { Alert, Badge, Button, DataTable, PageHeader, Pagination, TextField, type Column } from '@/shared/ui'
import styles from './Clients.module.css'
import { clientsOf } from './model/useClients'

const t = translator('clients')
const common = translator('common')

const CLIENTS_TITLE = translator('layout')('myClients')
/** Each client is six queries: only those of the visible page are requested. */
export const PAGE_SIZE = 10
/** The DGII's forms are only for Dominican companies; another country's would answer 403. */
const DGII_COUNTRY = 'DO'
const FRESH = { refetchOnMountOrArgChange: true } as const

const STATES: Readonly<Record<FilingState, { tone: 'success' | 'warning' | 'danger' | 'neutral'; label: string }>> = {
  FILED: { tone: 'success', label: t('filed') }, PENDING: { tone: 'warning', label: t('pending') },
  OVERDUE: { tone: 'danger', label: t('overdue') }, IN_PROGRESS: { tone: 'neutral', label: t('inProgress') },
}

const fold = (text: string) => text.normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase()

/** What each company the user handles as an accountant still has to file. */
export function ClientsPage() {
  const { data } = useGetMyCompaniesQuery(undefined, FRESH)
  const { data: invitations } = useGetMyInvitationsQuery()
  const [month, selectMonth] = useReportMonth()
  const [search, setSearch] = useState('')
  const [page, setPage] = useState(0)
  const [marking, setMarking] = useState<{ client: MyCompanyBody; form: TaxForm } | null>(null)
  const dispatch = useAppDispatch()
  const navigate = useNavigate()

  const clients = clientsOf(data)
  const term = fold(search.trim())
  const found = term ? clients.filter((c) => fold(c.companyName).includes(term)) : clients
  const totalPages = Math.ceil(found.length / PAGE_SIZE)
  // A client that removes the access may leave the last page without rows.
  const current = Math.max(0, Math.min(page, totalPages - 1))
  const pending = invitations?.length ?? 0

  const open = (client: MyCompanyBody, path: string) => {
    selectCompany(dispatch, client.companyId)
    navigate(path)
  }
  const columns: readonly Column<MyCompanyBody>[] = [
    {
      key: 'company', header: t('company'),
      render: (c) => (
        <div className={styles.cell}>
          <strong>{c.companyName}</strong>
          <Button variant="link" aria-label={t('enterCompany', { company: c.companyName })} onClick={() => open(c, '/')}>{t('enter')}</Button>
        </div>
      ),
    },
    { key: 'month', header: t('month'), render: (c) => <ClosingCell client={c} month={month} onOpen={() => open(c, '/reports/month-closing')} /> },
    ...TAX_FORMS.map((form): Column<MyCompanyBody> => ({
      key: form, header: FORM_LABELS[form],
      render: (c) => (c.country !== DGII_COUNTRY ? <small>{t('notApplicable')}</small> : (
        <FormCell client={c} month={month} form={form} onOpen={() => open(c, `${FORM_PATHS[form]}?month=${month}`)}
          onMark={() => setMarking({ client: c, form })} />
      )),
    })),
  ]
  return (
    <div className={styles.page}>
      <PageHeader title={CLIENTS_TITLE} description={common('clientsDescription')} />
      {pending > 0 && (
        <Alert>
          {common('pendingInvitations', { count: pending })} <Link to="/invitations">{t('seeInvitations')}</Link>
        </Alert>
      )}
      <div className={styles.toolbar}>
        <MonthPicker month={month} onChange={selectMonth} />
        <div className={styles.search}>
          <TextField label={t('searchClient')} type="search" value={search} onChange={(e) => { setSearch(e.target.value); setPage(0) }} />
        </div>
      </div>
      <p className={styles.note}>
        {t('dueNote', {
          month: monthLabel(month), due: formatBusinessDate(formDueDate('606', month)), dueIt1: formatBusinessDate(formDueDate('IT1', month)),
        })}
      </p>
      <DataTable caption={CLIENTS_TITLE} columns={columns} rows={found.slice(current * PAGE_SIZE, (current + 1) * PAGE_SIZE)}
        rowKey={(c) => String(c.companyId)} emptyState={<p>{t('noMatch')}</p>}
        footer={<Pagination page={{ page: current, size: PAGE_SIZE, totalElements: found.length, totalPages }} onPageChange={setPage} />} />
      <p className={styles.note}>
        {t('it1Note')}
      </p>
      {marking && (
        <MarkFiledDialog companyId={marking.client.companyId} companyName={marking.client.companyName} month={month} form={marking.form}
          onClose={() => setMarking(null)} />
      )}
    </div>
  )
}

type CellQuery = { error?: unknown; isFetching: boolean; refetch: () => unknown }

/** One client's failure does not affect the others. */
function Loaded<T>({ query, data, children }: { query: CellQuery; data: T | undefined; children: (data: T) => ReactNode }) {
  if (data !== undefined) return <>{children(data)}</>
  if (query.error && !query.isFetching) {
    return <small>{t('unavailable')} <Button variant="link" onClick={() => void query.refetch()}>{common('retry')}</Button></small>
  }
  return <small>{common('loading')}</small>
}

function ClosingCell({ client, month, onOpen }: { client: MyCompanyBody; month: string; onOpen: () => void }) {
  const query = useGetMonthClosingQuery({ companyId: client.companyId }, FRESH)
  return (
    <div className={styles.cell}>
      <Loaded query={query} data={query.currentData}>
        {({ closedThrough }) => (closedThrough !== null && closedThrough >= endOfMonth(month) ? <Badge tone="success">{t('closed')}</Badge> : <Badge>{t('open')}</Badge>)}
      </Loaded>
      <Button variant="link" aria-label={t('seeClosingOf', { company: client.companyName })} onClick={onOpen}>{t('seeClosing')}</Button>
    </div>
  )
}

type FormCellProps = { client: MyCompanyBody; month: string; form: TaxForm; onOpen: () => void; onMark: () => void }

function FormCell({ client, month, form, onOpen, onMark }: FormCellProps) {
  const params = { companyId: client.companyId, month }
  // The same query for the four forms: RTK Query requests it once.
  const query = useGetTaxFilingsQuery(params, FRESH)
  const label = FORM_LABELS[form]
  return (
    <div className={styles.cell}>
      <Loaded query={query} data={query.currentData}>
        {({ filings }) => {
          const filing = filings.find((f) => f.form === form)
          const state = filingState(filing, form, month, todayIso())
          return (
            <>
              <Badge tone={STATES[state].tone}>{STATES[state].label}{filing && ` ${formatBusinessDate(filing.filedOn)}`}</Badge>
              {(state === 'PENDING' || state === 'OVERDUE') && (
                <Button variant="link" aria-label={t('markFiledOf', { form: label, company: client.companyName })} onClick={onMark}>{MARK_FILED}</Button>
              )}
            </>
          )
        }}
      </Loaded>
      {form === '606' && <Problems606 {...params} />}
      {form === '607' && <Problems607 {...params} />}
      {form === 'IT1' && <It1Result {...params} />}
      <Button variant="link" aria-label={t('seeFormOf', { form: label, company: client.companyName })} onClick={onOpen}>{t('seeForm', { form: label })}</Button>
    </div>
  )
}

type Params = { companyId: number; month: string }
type Checked = { taxId: string | null; rows: readonly { problems: readonly unknown[] }[] }

function Problems({ taxId, rows }: Checked) {
  const count = rows.filter((r) => r.problems.length > 0).length
  if (taxId === null) return <Badge tone="danger">{t('missingTaxId')}</Badge>
  if (count > 0) return <Badge tone="warning">{t('withProblems', { n: count })}</Badge>
  return <small>{rows.length === 0 ? t('noReceipts') : t('noProblems')}</small>
}

function Problems606(params: Params) {
  const query = useGetReport606Query(params, FRESH)
  return <Loaded query={query} data={query.currentData}>{(report) => <Problems {...report} />}</Loaded>
}

function Problems607(params: Params) {
  const query = useGetReport607Query(params, FRESH)
  return <Loaded query={query} data={query.currentData}>{(report) => <Problems {...report} />}</Loaded>
}

/** There may be a credit balance and, separately, withholdings from suppliers to pay. */
function it1Result({ newCredit, total }: It1): string[] {
  const lines = [
    ...(Number(total) > 0 ? [t('toPay', { amount: formatMoney(total) })] : []), ...(Number(newCredit) > 0 ? [t('credit', { amount: formatMoney(newCredit) })] : []),
  ]
  return lines.length > 0 ? lines : [t('nothingToPay')]
}

function It1Result(params: Params) {
  const sales = useGetSalesIt1Query(params, FRESH)
  const purchases = useGetPurchasesIt1Query(params, FRESH)
  const query = {
    error: sales.error ?? purchases.error, isFetching: sales.isFetching || purchases.isFetching,
    refetch: () => { void sales.refetch(); void purchases.refetch() },
  }
  const data = sales.currentData && purchases.currentData
    && calculateIt1(sales.currentData, purchases.currentData, entriesOf(entriesFormValues(sales.currentData)))
  return <Loaded query={query} data={data}>{(it1) => <>{it1Result(it1).map((line) => <small key={line}>{line}</small>)}</>}</Loaded>
}
