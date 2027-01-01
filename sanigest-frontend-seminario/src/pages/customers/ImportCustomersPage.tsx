import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { ImportPage } from '@/components/data-import/ImportPage'
import { translator } from '@/shared/i18n'
import { useImportCustomersMutation } from '@/apis/customers/customersApi'
import { useCustomersAccess } from '@/hooks/access/customersAccess'
import { customerImport } from '@/services/customers/customerImport'

const t = translator('customers')

const NOUN = { singular: t('nounOne'), plural: t('nounMany') }

export function ImportCustomersPage() {
  const companyId = useActiveCompanyId() as number
  const { canRead } = useCustomersAccess()
  const [send] = useImportCustomersMutation()
  return (
    <ImportPage title={t('importTitle')} noun={NOUN} listPath={canRead ? '/customers' : undefined} spec={customerImport}
      preview={['fullName', 'taxId', 'primaryPhone', 'paymentTerm']}
      send={(rows, validateOnly) => send({ companyId, rows, validateOnly }).unwrap()} />
  )
}
