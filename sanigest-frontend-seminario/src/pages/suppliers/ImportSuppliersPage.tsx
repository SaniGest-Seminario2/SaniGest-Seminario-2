import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { ImportPage } from '@/components/data-import/ImportPage'
import { translator } from '@/shared/i18n'
import { useImportSuppliersMutation } from '@/apis/suppliers/suppliersApi'
import { supplierImport } from '@/services/suppliers/supplierImport'
import { useSuppliersAccess } from '@/hooks/access/suppliersAccess'
import { SuppliersGuard } from '@/components/suppliers/SuppliersGuard'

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
