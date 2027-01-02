import { useLocation, useParams } from 'react-router'
import { RecordHistory } from '@/components/audit/RecordHistory'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { RecordStatus } from '@/components/common/RecordStatus'
import { RecordField as Field, RecordTabs } from '@/components/common/RecordTabs'
import record from '@/components/common/record.module.css'
import { useSavedNotice } from '@/hooks/common/useSavedNotice'
import { translator } from '@/shared/i18n'
import { countryName } from '@/shared/lib/countries'
import { formatTaxId } from '@/shared/lib/dominicanTaxId'
import { initials } from '@/shared/lib/initials'
import { listPathFrom, type FromList } from '@/shared/lib/recordNavigation'
import { BackLink, Alert, LinkButton, PageHeader, Panel } from '@/components/ui'
import { useGetCustomerQuery } from '@/apis/customers/customersApi'
import { CustomerBalanceField } from '@/components/customers/CustomerBalanceField'
import { CustomerPriceList } from '@/components/products/CustomerPriceList'
import { CustomerInvoices } from '@/components/sales/CustomerInvoices'
import { CustomerPayments } from '@/components/receivables/CustomerPayments'
import { CustomerStatement } from '@/components/receivables/CustomerStatement'
import { CustomersGuard } from '@/components/customers/CustomersGuard'
import { useCustomersAccess } from '@/hooks/access/customersAccess'
import { usePermission } from '@/hooks/company/usePermission'
import {
  CATEGORY_LABELS, CUSTOMER_STATUS_LABELS, CUSTOMER_TYPE_LABELS, FISCAL_RECEIPT_LABELS, PAYMENT_TERM_LABELS,
  type CustomerDetail,
} from '@/types/customers'

const t = translator('customers')
const common = translator('common')
const doc = translator('documents')
const audit = translator('audit')

/** Values of `?tab=`; the first one is the one opened by default and does not appear in the URL. */
const TABS = [
  { id: 'info', label: t('info') },
  { id: 'invoices', label: t('invoices') },
  { id: 'payments', label: t('payments') },
  { id: 'statement', label: t('statement') },
  { id: 'audit', label: audit('history') },
] as const
type TabId = (typeof TABS)[number]['id']

export function CustomerDetailRoute() {
  const { customerId = '' } = useParams()
  return <CustomersGuard need="read"><CustomerDetailPage key={customerId} id={customerId} /></CustomersGuard>
}

/** `#ficha-cliente` of the mockup. */
function CustomerDetailPage({ id }: { id: string }) {
  const companyId = useActiveCompanyId() as number
  const { state } = useLocation()
  const listPath = listPathFrom(state, '/customers')
  const saved = useSavedNotice()
  const { data, error, isFetching, refetch } = useGetCustomerQuery({ companyId, id }, { refetchOnMountOrArgChange: true })
  return (
    <>
      <PageHeader nested title={t('title')} />
      {saved && <Alert variant="success">{common('changesSaved')}</Alert>}
      {data && !error
        ? <CustomerCard customer={data} listPath={listPath} />
        : <RecordStatus error={isFetching ? undefined : error} listPath={listPath} onRetry={() => void refetch()}
            notFoundText={t('notFound')} />}
    </>
  )
}

function CustomerCard({ customer, listPath }: { customer: CustomerDetail; listPath: string }) {
  const { canUpdate } = useCustomersAccess()
  const canReadAudit = usePermission('AUDIT_READ')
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
          {canUpdate && <LinkButton variant="primary" to={`/customers/${customer.id}/edit`} state={from}>{common('edit')}</LinkButton>}
        </div>
      </div>
      <RecordTabs label={t('customerInfo')} tabs={TABS.filter(({ id }) => id !== 'audit' || canReadAudit)}>
        {(tab) => <TabContent tab={tab} customer={customer} />}
      </RecordTabs>
    </Panel>
  )
}

function TabContent({ tab, customer }: { tab: TabId; customer: CustomerDetail }) {
  const account = { companyId: customer.companyId, customerId: customer.id }
  switch (tab) {
    case 'invoices':
      return <CustomerInvoices {...account} />
    case 'payments':
      return <CustomerPayments {...account} />
    case 'statement':
      return <CustomerStatement {...account} />
    case 'audit':
      return <div className={record.wide}><RecordHistory companyId={customer.companyId} documentType="CUSTOMER" documentId={customer.id} /></div>
    case 'info':
      return (
        <>
          <Field label={common('phone')} value={customer.primaryPhone} />
          <Field label={common('emailShort')} value={customer.email} />
          <Field label={doc('paymentCondition')} value={PAYMENT_TERM_LABELS[customer.paymentTerm]} />
          <CustomerBalanceField {...account} />
          <Field label={t('taxId')} value={formatTaxId(customer.taxId)} />
          <Field label={t('otherPhone')} value={customer.secondaryPhone} />
          <Field label={common('address')} value={customer.address} />
          <Field label={t('province')} value={customer.province} />
          <Field label={t('municipality')} value={customer.municipality} />
          <Field label={t('country')} value={customer.country && countryName(customer.country)} />
          <Field label={t('usualReceipt')} value={FISCAL_RECEIPT_LABELS[customer.fiscalReceiptType]} />
          <Field label={common('category')} value={CATEGORY_LABELS[customer.category]} />
          <CustomerPriceList {...account} category={customer.category} />
          <Field label={doc('remarks')} value={customer.notes} />
        </>
      )
  }
}
