import { useLocation, useSearchParams } from 'react-router'
import { getErrorMessage } from '@/shared/api'
import { ListPanel } from '@/shared/components/ListPanel'
import { useListQueryParams } from '@/shared/hooks/useListQueryParams'
import { formatDate } from '@/shared/lib/formatDate'
import { LinkButton, PageHeader, Tabs, type Column } from '@/shared/ui'
import { ACTIVITY, NAME, PLAN, STATUS } from './companyColumns'
import { PAYMENT_COLUMNS } from './paymentColumns'
import { useGetPlatformCompaniesQuery, useGetPlatformPaymentsQuery } from './platformApi'
import { SITUATIONS, type PlatformCompany, type PlatformPayment, type Situation } from './types'

const PATH = '/platform/subscriptions'
const RESULTS = ['APPROVED', 'DECLINED'] as const
type Result = (typeof RESULTS)[number]

const TABS: Readonly<Record<Situation, { label: string; date?: string; empty: string }>> = {
  TRIAL_ENDING: { label: 'Pruebas por vencer', date: 'Termina la prueba', empty: 'Ninguna prueba termina en los próximos 7 días.' },
  RENEWAL_FAILED: { label: 'Renovaciones fallidas', date: 'Queda en solo lectura', empty: 'No hay renovaciones rechazadas sin pagar.' },
  CANCELLATION: { label: 'Cancelaciones', date: 'Fin de lo pagado', empty: 'Ninguna empresa ha cancelado su renovación.' },
  COMPLIMENTARY: { label: 'Pro sin costo', empty: 'Ninguna empresa usa Pro sin costo.' },
}

/** Los cobros y las suscripciones que conviene revisar. La pestaña va en `?view=`. */
export function PlatformSubscriptionsPage() {
  const [params] = useSearchParams()
  const view = SITUATIONS.find((s) => s === params.get('view'))
  return (
    <>
      <PageHeader title="Suscripciones y cobros" description="Lo que se ha cobrado y las empresas que conviene revisar." />
      <Tabs label="Suscripciones y cobros" items={[
        { to: PATH, label: 'Cobros', active: view === undefined },
        ...SITUATIONS.map((s) => ({ to: `${PATH}?view=${s}`, label: TABS[s].label, active: s === view })),
      ]}>
        {view === undefined ? <Payments /> : <Companies key={view} situation={view} />}
      </Tabs>
    </>
  )
}

const [DATE, ...REST] = PAYMENT_COLUMNS.map((column): Column<PlatformPayment> => ({ ...column, render: (p) => column.render(p.payment) }))
const COLUMNS: readonly Column<PlatformPayment>[] = [
  DATE, { key: 'company', header: 'Empresa', render: (p) => p.companyName }, ...REST,
]

function Payments() {
  const list = useListQueryParams<Result>({ statuses: RESULTS })
  const { data, error, isFetching, refetch } = useGetPlatformPaymentsQuery(
    { page: list.page, size: 20, result: list.status }, { refetchOnMountOrArgChange: true })
  return (
    <ListPanel
      caption="Cobros"
      filter={{
        label: 'Resultado', value: list.status ?? '',
        options: [{ value: '', label: 'Todos' }, { value: 'APPROVED', label: 'Aprobados' }, { value: 'DECLINED', label: 'Rechazados' }],
        onChange: (value) => list.setStatus(value === '' ? undefined : (value as Result)),
      }}
      columns={COLUMNS}
      rowKey={(p) => p.payment.id}
      data={data}
      loading={isFetching}
      errorMessage={error ? getErrorMessage(error) : null}
      onRetry={() => void refetch()}
      onPageChange={list.setPage}
      emptyText="Aún no hay cobros."
      noResultsText="No hay cobros para mostrar"
      filtered={list.hasFilters}
      noun="cobros"
      showTotal
    />
  )
}

function Companies({ situation }: { situation: Situation }) {
  const location = useLocation()
  const list = useListQueryParams({})
  const { data, error, isFetching, refetch } = useGetPlatformCompaniesQuery(
    { page: list.page, size: 20, q: list.q, situation }, { refetchOnMountOrArgChange: true })
  const { label, date, empty } = TABS[situation]
  const columns: readonly Column<PlatformCompany>[] = [
    NAME, PLAN, STATUS,
    ...(date === undefined ? [] : [{
      key: 'date', header: date, render: (c: PlatformCompany) => formatDate(situation === 'RENEWAL_FAILED' ? c.blockedAt : c.periodEnd),
    }]),
    ACTIVITY,
  ]
  return (
    <ListPanel
      caption={label}
      search={{ value: list.searchText, onChange: list.setSearchText, placeholder: 'Buscar nombre, RNC o cédula', label: 'Buscar' }}
      filter={[]}
      columns={columns}
      rowKey={(c) => String(c.companyId)}
      actions={(c) => (
        <LinkButton to={`/platform/companies/${c.companyId}`} state={{ from: location.pathname + location.search }}>Ver ficha</LinkButton>
      )}
      data={data}
      loading={isFetching}
      errorMessage={error ? getErrorMessage(error) : null}
      onRetry={() => void refetch()}
      onPageChange={list.setPage}
      emptyText={empty}
      noResultsText="No hay empresas para mostrar"
      filtered={list.hasFilters}
      noun="empresas"
      showTotal
    />
  )
}
