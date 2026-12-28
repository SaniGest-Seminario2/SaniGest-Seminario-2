import { useLocation, useParams } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { RecordStatus } from '@/shared/components/RecordStatus'
import { RecordField as Field, RecordTabs } from '@/shared/components/RecordTabs'
import record from '@/shared/components/record.module.css'
import { useSavedNotice } from '@/shared/hooks/useSavedNotice'
import { formatTaxId } from '@/shared/lib/dominicanTaxId'
import { initials } from '@/shared/lib/initials'
import { listPathFrom, type FromList } from '@/shared/lib/recordNavigation'
import { BackLink, Alert, LinkButton, PageHeader, Panel } from '@/shared/ui'
import { useGetCustomerQuery } from './api/customersApi'
import { CustomerBalanceField, CustomerInvoices, CustomerStatement, PAYMENTS_TEXT } from './CustomerAccount'
import { CustomersGuard } from './CustomersGuard'
import { useCustomersAccess } from './model/customersAccess'
import {
  CATEGORY_LABELS, CUSTOMER_STATUS_LABELS, CUSTOMER_TYPE_LABELS, FISCAL_RECEIPT_LABELS, PAYMENT_TERM_LABELS,
  type CustomerDetail,
} from './model/types'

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
      <PageHeader nested title="Clientes" />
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
  const from: FromList = { from: listPath }

  return (
    <Panel as="article" className={record.panel}>
      <BackLink to={listPath} />
      <div className={record.header}>
        <div className={record.identity}>
          <span className={record.initials} aria-hidden="true">{initials(customer.fullName)}</span>
          <div>
            <h2>{customer.fullName}</h2>
            <p>{CUSTOMER_TYPE_LABELS[customer.customerType]} · {CUSTOMER_STATUS_LABELS[customer.status]}</p>
          </div>
        </div>
        <div className={record.actions}>
          {canUpdate && <LinkButton variant="primary" to={`/customers/${customer.id}/edit`} state={from}>Editar</LinkButton>}
        </div>
      </div>
      <RecordTabs label="Información del cliente" tabs={TABS}>
        {(tab) => <TabContent tab={tab} customer={customer} />}
      </RecordTabs>
    </Panel>
  )
}

function TabContent({ tab, customer: c }: { tab: TabId; customer: CustomerDetail }) {
  const account = { companyId: c.companyId, customerId: c.id }
  switch (tab) {
    case 'invoices':
      return <CustomerInvoices {...account} />
    case 'payments':
      return <p>{PAYMENTS_TEXT}</p>
    case 'statement':
      return <CustomerStatement {...account} />
    case 'info':
      return (
        <>
          <Field label="Teléfono" value={c.primaryPhone} />
          <Field label="Correo" value={c.email} />
          <Field label="Condición de pago" value={PAYMENT_TERM_LABELS[c.paymentTerm]} />
          <CustomerBalanceField {...account} />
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
