import { useActiveCompanyId } from '@/features/company/useActiveCompanyId'
import { ImportPage } from '@/features/data-import/ImportPage'
import { translator } from '@/shared/i18n'
import { useImportSuppliersMutation } from './api/suppliersApi'
import { supplierImport } from './model/importSpec'
import { useSuppliersAccess } from '@/features/access/suppliersAccess'
import { SuppliersGuard } from './SuppliersGuard'

const t = translator('suppliers')

const NOUN = { singular: t('nounOne'), plural: t('nounMany') }

export function ImportSuppliersRoute() {
  return <SuppliersGuard need="create"><ImportSuppliersPage /></SuppliersGuard>
}

function ImportSuppliersPage() {
  const companyId = useActiveCompanyId() as number
  const { canRead } = useSuppliersAccess()
  const [send] = useImportSuppliersMutation()
  return (
    <ImportPage title={t('importTitle')} noun={NOUN} listPath={canRead ? '/suppliers' : undefined} spec={supplierImport}
      preview={['name', 'taxId', 'phone', 'category', 'paymentTerm']}
      send={(rows, validateOnly) => send({ companyId, rows, validateOnly }).unwrap()} />
  )
}
