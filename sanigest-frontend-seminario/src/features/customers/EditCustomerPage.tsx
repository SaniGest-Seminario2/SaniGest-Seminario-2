import { useLocation, useParams } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { RecordNotFound, RecordStatus } from '@/shared/components/RecordStatus'
import { useRecordEditor } from '@/shared/hooks/useRecordEditor'
import { translator } from '@/shared/i18n'
import { listPathFrom } from '@/shared/lib/recordNavigation'
import { PageHeader } from '@/shared/ui'
import { useGetCustomerQuery, useLazyGetCustomerQuery, useUpdateCustomerMutation } from './api/customersApi'
import { toCreateCustomerRequest, toCustomerFormValues } from './model/mappers'
import { CUSTOMER_FORM_FIELDS, type CustomerFormInput, type CustomerFormOutput } from './model/schemas'
import type { CustomerDetail } from './model/types'
import { CustomerForm } from './CustomerForm'
import { CustomersGuard } from './CustomersGuard'

const t = translator('customers')

const NOT_FOUND = t('notFound')

export function EditCustomerRoute() {
  const { customerId = '' } = useParams()
  return <CustomersGuard need="update"><EditCustomerPage key={customerId} id={customerId} /></CustomersGuard>
}

function EditCustomerPage({ id }: { id: string }) {
  const companyId = useAppSelector(selectActiveCompanyId) as number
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
        onSubmit={editor.submit} onCancel={editor.cancel} notice={editor.notice} />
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
