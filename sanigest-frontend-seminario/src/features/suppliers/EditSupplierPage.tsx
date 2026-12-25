import { useLocation, useParams } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { RecordNotFound, RecordStatus } from '@/shared/components/RecordStatus'
import { useRecordEditor } from '@/shared/hooks/useRecordEditor'
import { listPathFrom } from '@/shared/lib/recordNavigation'
import { PageHeader } from '@/shared/ui'
import { useGetSupplierQuery, useLazyGetSupplierQuery, useUpdateSupplierMutation } from './api/suppliersApi'
import { toCreateSupplierRequest, toSupplierFormValues } from './model/mappers'
import { SUPPLIER_FORM_FIELDS, type SupplierFormInput, type SupplierFormOutput } from './model/schemas'
import type { SupplierDetail } from './model/types'
import { SupplierForm } from './SupplierForm'
import { SuppliersGuard } from './SuppliersGuard'

const NOT_FOUND = 'Este proveedor no existe o ya no está disponible.'

export function EditSupplierRoute() {
  const { supplierId = '' } = useParams()
  return <SuppliersGuard need="update"><EditSupplierPage key={supplierId} id={supplierId} /></SuppliersGuard>
}

function EditSupplierPage({ id }: { id: string }) {
  const companyId = useAppSelector(selectActiveCompanyId) as number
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
    // La `key` remonta el formulario al cargar otra versión.
    content = (
      <SupplierForm key={editor.record.version} mode="edit" defaultValues={toSupplierFormValues(editor.record)}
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
      <PageHeader title="Proveedores" description="Consulta la información de proveedores." />
      {content}
    </>
  )
}
