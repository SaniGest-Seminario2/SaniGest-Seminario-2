import { useState, type ReactNode } from 'react'
import { Link, useNavigate } from 'react-router'
import { TABLE_PAGE_SIZE } from '@/constants/pagination'
import { useAppDispatch } from '@/hooks/common/useAppDispatch'
import { selectCompany } from '@/services/company/lastCompany'
import { useGetPurchasesIt1Query, useGetSalesIt1Query } from '@/apis/reports/it1Api'
import { useGetMonthClosingQuery } from '@/apis/reports/monthClosingApi'
import { useGetReport606Query } from '@/apis/reports/report606Api'
import { useGetReport607Query } from '@/apis/reports/salesTaxReportsApi'
import { useGetTaxFilingsQuery } from '@/apis/reports/taxFilingsApi'
import { MARK_FILED } from '@/constants/reports'
import { MarkFiledDialog } from '@/components/reports/MarkFiledDialog'
import { calculateIt1, entriesFormValues, entriesOf, type It1 } from '@/services/reports/it1'
import { endOfMonth, monthLabel } from '@/services/reports/monthClosing'
import { filingState, FORM_LABELS, FORM_PATHS, formDueDate, TAX_FORMS, type FilingState, type TaxForm } from '@/services/reports/taxFilings'
import { useReportMonth } from '@/hooks/reports/useReportMonth'
import { MonthPicker } from '@/components/reports/TaxReport'
import { useGetMyCompaniesQuery, useGetMyInvitationsQuery } from '@/apis/session/sessionApi'
import { translator } from '@/shared/i18n'
import { formatBusinessDate, todayIso } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import type { MyCompanyBody } from '@/types/membership'
import { Alert, Badge, Button, DataTable, PageHeader, Pagination, TextField, type Column } from '@/components/ui'
import styles from './Clients.module.css'
import { clientsOf } from '@/hooks/clients/useClients'

const t = translator('clients')
const common = translator('common')

const CLIENTS_TITLE = translator('layout')('myClients')
/** Each client is six queries: only those of the visible page are requested. */
/** The DGII's forms are only for Dominican companies; another country's would answer 403. */
const DGII_COUNTRY = 'DO'
const FRESH = { refetchOnMountOrArgChange: true } as const

const STATES: Readonly<Record<FilingState, { tone: 'success' | 'warning' | 'danger' | 'neutral'; label: string }>> = {
  FILED: { tone: 'success', label: t('filed') }, PENDING: { tone: 'warning', label: t('pending') },
  OVERDUE: { tone: 'danger', label: t('overdue') }, IN_PROGRESS: { tone: 'neutral', label: t('inProgress') },
}

const normalizeForSearch = (text: string) => text.normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase()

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
  const term = normalizeForSearch(search.trim())
  const found = term ? clients.filter((client) => normalizeForSearch(client.companyName).includes(term)) : clients
  const totalPages = Math.ceil(found.length / TABLE_PAGE_SIZE)
  // A client that removes the access may leave the last page without rows.
  const current = Math.max(0, Math.min(page, totalPages - 1))
  const pending = invitations?.length ?? 0

  const openClient = (client: MyCompanyBody, path: string) => {
    selectCompany(dispatch, client.companyId)
    navigate(path)
  }
  const columns: readonly Column<MyCompanyBody>[] = [
    {
      key: 'company', header: t('company'),
      render: (company) => (
        <div className={styles.cell}>
          <strong>{company.companyName}</strong>
          <Button variant="link" aria-label={t('enterCompany', { company: company.companyName })} onClick={() => openClient(company, '/')}>{t('enter')}</Button>
        </div>
      ),
    },
    { key: 'month', header: t('month'), render: (company) => <ClosingCell client={company} month={month} onOpen={() => openClient(company, '/reports/month-closing')} /> },
    ...TAX_FORMS.map((form): Column<MyCompanyBody> => ({
      key: form, header: FORM_LABELS[form],
      render: (company) => (company.country !== DGII_COUNTRY ? <small>{t('notApplicable')}</small> : (
        <FormCell client={company} month={month} form={form} onOpen={() => openClient(company, `${FORM_PATHS[form]}?month=${month}`)}
          onMark={() => setMarking({ client: company, form })} />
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
          <TextField label={t('searchClient')} type="search" value={search} onChange={(event) => { setSearch(event.target.value); setPage(0) }} />
        </div>
      </div>
      <p className={styles.note}>
        {t('dueNote', {
          month: monthLabel(month), due: formatBusinessDate(formDueDate('606', month)), dueIt1: formatBusinessDate(formDueDate('IT1', month)),
        })}
      </p>
      <DataTable caption={CLIENTS_TITLE} columns={columns} rows={found.slice(current * TABLE_PAGE_SIZE, (current + 1) * TABLE_PAGE_SIZE)}
        rowKey={(company) => String(company.companyId)} emptyState={<p>{t('noMatch')}</p>}
        footer={<Pagination page={{ page: current, size: TABLE_PAGE_SIZE, totalElements: found.length, totalPages }} onPageChange={setPage} />} />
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
function LoadedCell<T>({ query, data, children }: { query: CellQuery; data: T | undefined; children: (data: T) => ReactNode }) {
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
      <LoadedCell query={query} data={query.currentData}>
        {({ closedThrough }) => (closedThrough !== null && closedThrough >= endOfMonth(month) ? <Badge tone="success">{t('closed')}</Badge> : <Badge>{t('open')}</Badge>)}
      </LoadedCell>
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
      <LoadedCell query={query} data={query.currentData}>
        {({ filings }) => {
          const filing = filings.find((filing) => filing.form === form)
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
      </LoadedCell>
      {form === '606' && <Report606Problems {...params} />}
      {form === '607' && <Report607Problems {...params} />}
      {form === 'IT1' && <It1ResultCell {...params} />}
      <Button variant="link" aria-label={t('seeFormOf', { form: label, company: client.companyName })} onClick={onOpen}>{t('seeForm', { form: label })}</Button>
    </div>
  )
}

type ClientReportParams = { companyId: number; month: string }
type CheckedReport = { taxId: string | null; rows: readonly { problems: readonly unknown[] }[] }

function ReportProblems({ taxId, rows }: CheckedReport) {
  const count = rows.filter((row) => row.problems.length > 0).length
  if (taxId === null) return <Badge tone="danger">{t('missingTaxId')}</Badge>
  if (count > 0) return <Badge tone="warning">{t('withProblems', { n: count })}</Badge>
  return <small>{rows.length === 0 ? t('noReceipts') : t('noProblems')}</small>
}

function Report606Problems(params: ClientReportParams) {
  const query = useGetReport606Query(params, FRESH)
  return <LoadedCell query={query} data={query.currentData}>{(report) => <ReportProblems {...report} />}</LoadedCell>
}

function Report607Problems(params: ClientReportParams) {
  const query = useGetReport607Query(params, FRESH)
  return <LoadedCell query={query} data={query.currentData}>{(report) => <ReportProblems {...report} />}</LoadedCell>
}

/** There may be a credit balance and, separately, withholdings from suppliers to pay. */
function describeIt1Result({ newCredit, total }: It1): string[] {
  const lines = [
    ...(Number(total) > 0 ? [t('toPay', { amount: formatMoney(total) })] : []), ...(Number(newCredit) > 0 ? [t('credit', { amount: formatMoney(newCredit) })] : []),
  ]
  return lines.length > 0 ? lines : [t('nothingToPay')]
}

function It1ResultCell(params: ClientReportParams) {
  const sales = useGetSalesIt1Query(params, FRESH)
  const purchases = useGetPurchasesIt1Query(params, FRESH)
  const query = {
    error: sales.error ?? purchases.error, isFetching: sales.isFetching || purchases.isFetching,
    refetch: () => { void sales.refetch(); void purchases.refetch() },
  }
  const data = sales.currentData && purchases.currentData
    && calculateIt1(sales.currentData, purchases.currentData, entriesOf(entriesFormValues(sales.currentData)))
  return <LoadedCell query={query} data={data}>{(it1) => <>{describeIt1Result(it1).map((line) => <small key={line}>{line}</small>)}</>}</LoadedCell>
}
