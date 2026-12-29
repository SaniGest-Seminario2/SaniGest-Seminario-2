import { useState, type ReactNode } from 'react'
import { Link, useNavigate } from 'react-router'
import { useAppDispatch } from '@/app/hooks'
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
import { formatBusinessDate, todayIso } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import type { MyCompanyBody } from '@/shared/types/session'
import { Alert, Badge, Button, DataTable, PageHeader, Pagination, TextField, type Column } from '@/shared/ui'
import styles from './Clients.module.css'
import { clientsOf } from './model/useClients'

export const CLIENTS_TITLE = 'Mis clientes'
/** Cada cliente son seis consultas: se piden solo las de la página visible. */
export const PAGE_SIZE = 10
const FRESH = { refetchOnMountOrArgChange: true } as const

const STATES: Readonly<Record<FilingState, { tone: 'success' | 'warning' | 'danger' | 'neutral'; label: string }>> = {
  FILED: { tone: 'success', label: 'Presentado' }, PENDING: { tone: 'warning', label: 'Pendiente' },
  OVERDUE: { tone: 'danger', label: 'Vencido' }, IN_PROGRESS: { tone: 'neutral', label: 'Mes en curso' },
}

const fold = (text: string) => text.normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase()

/** Qué le falta declarar a cada empresa que el usuario lleva como contador. */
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
  // Un cliente que quita el acceso puede dejar sin filas la última página.
  const current = Math.max(0, Math.min(page, totalPages - 1))
  const pending = invitations?.length ?? 0

  const open = (client: MyCompanyBody, path: string) => {
    selectCompany(dispatch, client.companyId)
    navigate(path)
  }
  const columns: readonly Column<MyCompanyBody>[] = [
    {
      key: 'company', header: 'Empresa',
      render: (c) => (
        <div className={styles.cell}>
          <strong>{c.companyName}</strong>
          <Button variant="link" aria-label={`Entrar a ${c.companyName}`} onClick={() => open(c, '/')}>Entrar</Button>
        </div>
      ),
    },
    { key: 'month', header: 'Mes', render: (c) => <ClosingCell client={c} month={month} onOpen={() => open(c, '/reports/month-closing')} /> },
    ...TAX_FORMS.map((form): Column<MyCompanyBody> => ({
      key: form, header: FORM_LABELS[form],
      render: (c) => (
        <FormCell client={c} month={month} form={form} onOpen={() => open(c, `${FORM_PATHS[form]}?month=${month}`)}
          onMark={() => setMarking({ client: c, form })} />
      ),
    })),
  ]
  return (
    <div className={styles.page}>
      <PageHeader title={CLIENTS_TITLE} description="Qué falta por declarar en cada empresa que llevas como contador." />
      {pending > 0 && (
        <Alert>
          {pending === 1 ? 'Tienes 1 invitación pendiente.' : `Tienes ${pending} invitaciones pendientes.`} <Link to="/invitations">Ver invitaciones</Link>
        </Alert>
      )}
      <div className={styles.toolbar}>
        <MonthPicker month={month} onChange={selectMonth} />
        <div className={styles.search}>
          <TextField label="Buscar cliente" type="search" value={search} onChange={(e) => { setSearch(e.target.value); setPage(0) }} />
        </div>
      </div>
      <p className={styles.note}>
        De {monthLabel(month)}: el 606, el 607 y el 608 vencen el {formatBusinessDate(formDueDate('606', month))}, y el IT-1 el{' '}
        {formatBusinessDate(formDueDate('IT1', month))}.
      </p>
      <DataTable caption={CLIENTS_TITLE} columns={columns} rows={found.slice(current * PAGE_SIZE, (current + 1) * PAGE_SIZE)}
        rowKey={(c) => String(c.companyId)} emptyState={<p>Ningún cliente coincide con la búsqueda.</p>}
        footer={<Pagination page={{ page: current, size: PAGE_SIZE, totalElements: found.length, totalPages }} onPageChange={setPage} />} />
      <p className={styles.note}>
        El resultado del IT-1 es el del borrador de cada empresa: incluye lo que hayas guardado en él, como aduanas o retenciones de tarjetas.
      </p>
      {marking && (
        <MarkFiledDialog companyId={marking.client.companyId} companyName={marking.client.companyName} month={month} form={marking.form}
          onClose={() => setMarking(null)} />
      )}
    </div>
  )
}

type CellQuery = { error?: unknown; isFetching: boolean; refetch: () => unknown }

/** El fallo de un cliente no afecta a los demás. */
function Loaded<T>({ query, data, children }: { query: CellQuery; data: T | undefined; children: (data: T) => ReactNode }) {
  if (data !== undefined) return <>{children(data)}</>
  if (query.error && !query.isFetching) {
    return <small>No disponible. <Button variant="link" onClick={() => void query.refetch()}>Reintentar</Button></small>
  }
  return <small>Cargando…</small>
}

function ClosingCell({ client, month, onOpen }: { client: MyCompanyBody; month: string; onOpen: () => void }) {
  const query = useGetMonthClosingQuery({ companyId: client.companyId }, FRESH)
  return (
    <div className={styles.cell}>
      <Loaded query={query} data={query.currentData}>
        {({ closedThrough }) => (closedThrough !== null && closedThrough >= endOfMonth(month) ? <Badge tone="success">Cerrado</Badge> : <Badge>Abierto</Badge>)}
      </Loaded>
      <Button variant="link" aria-label={`Ver cierre de ${client.companyName}`} onClick={onOpen}>Ver cierre</Button>
    </div>
  )
}

type FormCellProps = { client: MyCompanyBody; month: string; form: TaxForm; onOpen: () => void; onMark: () => void }

function FormCell({ client, month, form, onOpen, onMark }: FormCellProps) {
  const params = { companyId: client.companyId, month }
  // La misma consulta para los cuatro formatos: RTK Query la pide una vez.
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
                <Button variant="link" aria-label={`${MARK_FILED} el ${label} de ${client.companyName}`} onClick={onMark}>{MARK_FILED}</Button>
              )}
            </>
          )
        }}
      </Loaded>
      {form === '606' && <Problems606 {...params} />}
      {form === '607' && <Problems607 {...params} />}
      {form === 'IT1' && <It1Result {...params} />}
      <Button variant="link" aria-label={`Ver ${label} de ${client.companyName}`} onClick={onOpen}>Ver {label}</Button>
    </div>
  )
}

type Params = { companyId: number; month: string }
type Checked = { taxId: string | null; rows: readonly { problems: readonly unknown[] }[] }

function Problems({ taxId, rows }: Checked) {
  const count = rows.filter((r) => r.problems.length > 0).length
  if (taxId === null) return <Badge tone="danger">Falta su RNC</Badge>
  if (count > 0) return <Badge tone="warning">{count} con problemas</Badge>
  return <small>{rows.length === 0 ? 'Sin comprobantes' : 'Sin problemas'}</small>
}

function Problems606(params: Params) {
  const query = useGetReport606Query(params, FRESH)
  return <Loaded query={query} data={query.currentData}>{(report) => <Problems {...report} />}</Loaded>
}

function Problems607(params: Params) {
  const query = useGetReport607Query(params, FRESH)
  return <Loaded query={query} data={query.currentData}>{(report) => <Problems {...report} />}</Loaded>
}

/** Puede haber saldo a favor y, aparte, retenciones a proveedores que pagar. */
function it1Result({ newCredit, total }: It1): string[] {
  const lines = [
    ...(Number(total) > 0 ? [`A pagar ${formatMoney(total)}`] : []), ...(Number(newCredit) > 0 ? [`Saldo a favor ${formatMoney(newCredit)}`] : []),
  ]
  return lines.length > 0 ? lines : ['Nada que pagar']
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
