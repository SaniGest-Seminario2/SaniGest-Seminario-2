import { useLocation, useParams } from 'react-router'
import { useActiveCompanyId } from '@/features/company/useActiveCompanyId'
import { RecordStatus } from '@/shared/components/RecordStatus'
import { RecordField as Field, RecordTabs } from '@/shared/components/RecordTabs'
import record from '@/shared/components/record.module.css'
import { useSavedNotice } from '@/shared/hooks/useSavedNotice'
import { translator } from '@/shared/i18n'
import { countryName } from '@/shared/lib/countries'
import { formatTaxId } from '@/shared/lib/dominicanTaxId'
import { initials } from '@/shared/lib/initials'
import { listPathFrom, type FromList } from '@/shared/lib/recordNavigation'
import { BackLink, Alert, LinkButton, PageHeader, Panel } from '@/shared/ui'
import { useGetCustomerQuery } from '@/features/customers/api/customersApi'
import { PAYMENTS_TEXT } from '@/features/customers/model/texts'
import { CustomerBalanceField } from '@/features/customers/CustomerBalanceField'
import { CustomerInvoices } from '@/features/sales/CustomerInvoices'
import { CustomerStatement } from '@/features/receivables/CustomerStatement'
import { CustomersGuard } from '@/features/customers/CustomersGuard'
import { useCustomersAccess } from '@/features/access/customersAccess'
import {
  CATEGORY_LABELS, CUSTOMER_STATUS_LABELS, CUSTOMER_TYPE_LABELS, FISCAL_RECEIPT_LABELS, PAYMENT_TERM_LABELS,
  type CustomerDetail,
} from '@/features/customers/model/types'

const t = translator('customers')
const common = translator('common')
const doc = translator('documents')

/** Values of `?tab=`; the first one is the one opened by default and does not appear in the URL. */
const TABS = [
  { id: 'info', label: t('info') },
  { id: 'invoices', label: t('invoices') },
  { id: 'payments', label: t('payments') },
  { id: 'statement', label: t('statement') },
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
      <RecordTabs label={t('customerInfo')} tabs={TABS}>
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
          <Field label={common('phone')} value={c.primaryPhone} />
          <Field label={common('emailShort')} value={c.email} />
          <Field label={doc('paymentCondition')} value={PAYMENT_TERM_LABELS[c.paymentTerm]} />
          <CustomerBalanceField {...account} />
          <Field label={t('taxId')} value={formatTaxId(c.taxId)} />
          <Field label={t('otherPhone')} value={c.secondaryPhone} />
          <Field label={common('address')} value={c.address} />
          <Field label={t('province')} value={c.province} />
          <Field label={t('municipality')} value={c.municipality} />
          <Field label={t('country')} value={c.country && countryName(c.country)} />
          <Field label={t('usualReceipt')} value={FISCAL_RECEIPT_LABELS[c.fiscalReceiptType]} />
          <Field label={common('category')} value={CATEGORY_LABELS[c.category]} />
          <Field label={doc('remarks')} value={c.notes} />
        </>
      )
  }
}
