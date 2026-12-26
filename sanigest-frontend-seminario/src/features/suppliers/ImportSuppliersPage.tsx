import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { ImportPage } from '@/features/data-import/ImportPage'
import { useImportSuppliersMutation } from './api/suppliersApi'
import { supplierImport } from './model/importSpec'
import { useSuppliersAccess } from './model/suppliersAccess'
import { SuppliersGuard } from './SuppliersGuard'

const NOUN = { singular: 'proveedor', plural: 'proveedores' }

export function ImportSuppliersRoute() {
  return <SuppliersGuard need="create"><ImportSuppliersPage /></SuppliersGuard>
}

function ImportSuppliersPage() {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { canRead } = useSuppliersAccess()
  const [send] = useImportSuppliersMutation()
  return (
    <ImportPage title="Importar proveedores" noun={NOUN} listPath={canRead ? '/suppliers' : undefined} spec={supplierImport}
      preview={['name', 'taxId', 'phone', 'category', 'paymentTerm']}
      send={(rows, validateOnly) => send({ companyId, rows, validateOnly }).unwrap()} />
  )
}
