import { useLocation, useParams } from 'react-router'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { RecordNotFound, RecordStatus } from '@/components/common/RecordStatus'
import { RecordNotice } from '@/components/common/RecordNotice'
import { useRecordEditor } from '@/hooks/common/useRecordEditor'
import { translator } from '@/shared/i18n'
import { listPathFrom } from '@/shared/lib/recordNavigation'
import { PageHeader } from '@/components/ui'
import { useGetCustomerQuery, useLazyGetCustomerQuery, useUpdateCustomerMutation } from '@/apis/customers/customersApi'
import { toCreateCustomerRequest, toCustomerFormValues } from '@/services/customers/customerMappers'
import { CUSTOMER_FORM_FIELDS, type CustomerFormInput, type CustomerFormOutput } from '@/schemas/customers'
import type { CustomerDetail } from '@/types/customers'
import { CustomerForm } from '@/components/customers/CustomerForm'
import { CustomersGuard } from '@/components/customers/CustomersGuard'

const t = translator('customers')

const NOT_FOUND = t('notFound')

export function EditCustomerRoute() {
  const { customerId = '' } = useParams()
  return <CustomersGuard need="update"><EditCustomerPage key={customerId} id={customerId} /></CustomersGuard>
}

function EditCustomerPage({ id }: { id: string }) {
  const companyId = useActiveCompanyId() as number
  const { state } = useLocation()
  const listPath = listPathFrom(state, '/customers')
  const query = useGetCustomerQuery({ companyId, id }, { refetchOnMountOrArgChange: true })
  const [fetchCustomer] = useLazyGetCustomerQuery()
  const [updateCustomer] = useUpdateCustomerMutation()
  const editor = useRecordEditor<CustomerDetail, CustomerFormInput, CustomerFormOutput>({
    query,
    fields: CUSTOMER_FORM_FIELDS,
    uniqueField: 'taxId',
    save: (values, version) => updateCustomer({ companyId, id, body: { ...toCreateCustomerRequest(values), version } }).unwrap(),
    reload: () => fetchCustomer({ companyId, id }).unwrap(),
    detailPath: `/customers/${id}`,
    from: { from: listPath },
  })

  let content
  if (editor.isGone) {
    content = <RecordNotFound text={NOT_FOUND} listPath={listPath} />
  } else if (editor.record) {
    // The `key` remounts the form when another version is loaded.
    content = (
      <CustomerForm key={editor.record.version} mode="edit" defaultValues={toCustomerFormValues(editor.record)}
        onSubmit={editor.submit} onCancel={editor.cancel} notice={editor.notice && <RecordNotice notice={editor.notice} />} />
    )
  } else {
    content = (
      <RecordStatus error={query.isFetching ? undefined : query.error} notFoundText={NOT_FOUND} listPath={listPath}
        onRetry={() => void query.refetch()} />
    )
  }
  return (
    <>
      <PageHeader nested title={t('title')} />
      {content}
    </>
  )
}
