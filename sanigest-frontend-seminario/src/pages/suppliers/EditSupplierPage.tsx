import { useLocation, useParams } from 'react-router'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { RecordNotFound, RecordStatus } from '@/components/common/RecordStatus'
import { RecordNotice } from '@/components/common/RecordNotice'
import { useRecordEditor } from '@/hooks/common/useRecordEditor'
import { translator } from '@/shared/i18n'
import { listPathFrom } from '@/shared/lib/recordNavigation'
import { PageHeader } from '@/components/ui'
import { useGetSupplierQuery, useLazyGetSupplierQuery, useUpdateSupplierMutation } from '@/apis/suppliers/suppliersApi'
import { toCreateSupplierRequest, toSupplierFormValues } from '@/services/suppliers/supplierMappers'
import { SUPPLIER_FORM_FIELDS, type SupplierFormInput, type SupplierFormOutput } from '@/schemas/suppliers'
import type { SupplierDetail } from '@/types/suppliers'
import { SupplierForm } from '@/components/suppliers/SupplierForm'
import { SuppliersGuard } from '@/components/suppliers/SuppliersGuard'

const t = translator('suppliers')

const NOT_FOUND = t('notFound')

export function EditSupplierRoute() {
  const { supplierId = '' } = useParams()
  return <SuppliersGuard need="update"><EditSupplierPage key={supplierId} id={supplierId} /></SuppliersGuard>
}

function EditSupplierPage({ id }: { id: string }) {
  const companyId = useActiveCompanyId() as number
  const { state } = useLocation()
  const listPath = listPathFrom(state, '/suppliers')
  const query = useGetSupplierQuery({ companyId, id }, { refetchOnMountOrArgChange: true })
  const [fetchSupplier] = useLazyGetSupplierQuery()
  const [updateSupplier] = useUpdateSupplierMutation()
  const editor = useRecordEditor<SupplierDetail, SupplierFormInput, SupplierFormOutput>({
    query,
    fields: SUPPLIER_FORM_FIELDS,
    uniqueField: 'taxId',
    save: (values, version) => updateSupplier({ companyId, id, body: { ...toCreateSupplierRequest(values), version } }).unwrap(),
    reload: () => fetchSupplier({ companyId, id }).unwrap(),
    detailPath: `/suppliers/${id}`,
    from: { from: listPath },
  })

  let content
  if (editor.isGone) {
    content = <RecordNotFound text={NOT_FOUND} listPath={listPath} />
  } else if (editor.record) {
    // The `key` remounts the form when another version is loaded.
    content = (
      <SupplierForm key={editor.record.version} mode="edit" defaultValues={toSupplierFormValues(editor.record)}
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
