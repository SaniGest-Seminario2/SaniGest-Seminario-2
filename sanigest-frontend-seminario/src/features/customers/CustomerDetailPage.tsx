import { useLocation, useParams, useSearchParams } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { RecordStatus } from '@/shared/components/RecordStatus'
import record from '@/shared/components/record.module.css'
import { useSavedNotice } from '@/shared/hooks/useSavedNotice'
import { formatTaxId } from '@/shared/lib/dominicanTaxId'
import { formatMoney } from '@/shared/lib/money'
import { listPathFrom, type FromList } from '@/shared/lib/recordNavigation'
import { Alert, Button, LinkButton, PageHeader, Panel } from '@/shared/ui'
import { useGetCustomerQuery } from './api/customersApi'
import { CustomersGuard } from './CustomersGuard'
import { useCustomersAccess } from './model/customersAccess'
import {
  CATEGORY_LABELS, CUSTOMER_STATUS_LABELS, CUSTOMER_TYPE_LABELS, FISCAL_RECEIPT_LABELS, PAYMENT_TERM_LABELS,
  type CustomerDetail,
} from './model/types'
import styles from './CustomerDetailPage.module.css'

const EMPTY = 'Sin información'

/** Valores de `?tab=`; el primero es el que se abre por defecto y no aparece en la URL. */
const TABS = [
  { id: 'info', label: 'Información' },
  { id: 'invoices', label: 'Facturas' },
  { id: 'payments', label: 'Pagos' },
  { id: 'statement', label: 'Estado de cuenta' },
] as const
type TabId = (typeof TABS)[number]['id']

export function CustomerDetailRoute() {
  const { customerId = '' } = useParams()
  return <CustomersGuard need="read"><CustomerDetailPage key={customerId} id={customerId} /></CustomersGuard>
}

/** `#ficha-cliente` de la maqueta. */
function CustomerDetailPage({ id }: { id: string }) {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { state } = useLocation()
  const listPath = listPathFrom(state, '/customers')
  const saved = useSavedNotice()
  const { data, error, isFetching, refetch } = useGetCustomerQuery({ companyId, id }, { refetchOnMountOrArgChange: true })
  return (
    <>
      <PageHeader title="Clientes" description="Consulta y administra los clientes de tu empresa." />
      {saved && <Alert variant="success">Cambios guardados</Alert>}
      {data && !error
        ? <CustomerCard customer={data} listPath={listPath} />
        : <RecordStatus error={isFetching ? undefined : error} listPath={listPath} onRetry={() => void refetch()}
            notFoundText="Este cliente no existe o ya no está disponible." />}
    </>
  )
}

function CustomerCard({ customer, listPath }: { customer: CustomerDetail; listPath: string }) {
  const { canUpdate } = useCustomersAccess()
  const { state } = useLocation()
  const [params, setParams] = useSearchParams()
  const tab: TabId = TABS.find((t) => t.id === params.get('tab'))?.id ?? 'info'
  const from: FromList = { from: listPath }

  function selectTab(next: TabId) {
    // Conserva el estado: lleva la URL del listado. Reemplaza, para que "atrás" salga de la ficha.
    setParams(next === 'info' ? {} : { tab: next }, { replace: true, state })
  }

  return (
    <Panel as="article" className={record.panel}>
      <div className={record.header}>
        <div>
          <h2>{customer.fullName}</h2>
          <p>{CUSTOMER_TYPE_LABELS[customer.customerType]} · {CUSTOMER_STATUS_LABELS[customer.status]}</p>
        </div>
        <div className={record.actions}>
          {canUpdate && <LinkButton to={`/customers/${customer.id}/edit`} state={from}>Editar</LinkButton>}
          <LinkButton to={listPath}>Volver al listado</LinkButton>
        </div>
      </div>
      <div className={styles.tabs} role="group" aria-label="Información del cliente">
        {TABS.map(({ id, label }) => (
          <Button key={id} variant="secondary" aria-pressed={id === tab} onClick={() => selectTab(id)}>{label}</Button>
        ))}
      </div>
      <div className={styles.content}><TabContent tab={tab} customer={customer} /></div>
    </Panel>
  )
}

function TabContent({ tab, customer: c }: { tab: TabId; customer: CustomerDetail }) {
  const balance = c.outstandingBalance && formatMoney(c.outstandingBalance)
  switch (tab) {
    case 'invoices':
      return <p>Las facturas estarán disponibles cuando se habilite Facturación.</p>
    case 'payments':
      return <p>El historial de pagos estará disponible cuando se habilite Caja y cobros.</p>
    case 'statement':
      return (
        <>
          <Field label="Balance pendiente" value={balance} />
          <p>El detalle estará disponible cuando se habilite Cuentas por cobrar.</p>
        </>
      )
    case 'info':
      return (
        <>
          <Field label="Teléfono" value={c.primaryPhone} />
          <Field label="Correo" value={c.email} />
          <Field label="Condición de pago" value={PAYMENT_TERM_LABELS[c.paymentTerm]} />
          <Field label="Balance pendiente" value={balance} />
          <Field label="Cédula o RNC" value={formatTaxId(c.taxId)} />
          <Field label="Teléfono alternativo" value={c.secondaryPhone} />
          <Field label="Dirección" value={c.address} />
          <Field label="Provincia" value={c.province} />
          <Field label="Municipio" value={c.municipality} />
          <Field label="País" value={c.country} />
          <Field label="Comprobante habitual" value={FISCAL_RECEIPT_LABELS[c.fiscalReceiptType]} />
          <Field label="Categoría" value={CATEGORY_LABELS[c.category]} />
          <Field label="Observaciones" value={c.notes} />
        </>
      )
  }
}

function Field({ label, value }: { label: string; value: string | null }) {
  return (
    <div>
      <small>{label}</small>
      <strong>{value || EMPTY}</strong>
    </div>
  )
}
