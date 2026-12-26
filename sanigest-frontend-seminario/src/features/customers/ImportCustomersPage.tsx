import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { ImportPage } from '@/features/data-import/ImportPage'
import { useImportCustomersMutation } from './api/customersApi'
import { useCustomersAccess } from './model/customersAccess'
import { customerImport } from './model/importSpec'

const NOUN = { singular: 'cliente', plural: 'clientes' }

export function ImportCustomersPage() {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { canRead } = useCustomersAccess()
  const [send] = useImportCustomersMutation()
  return (
    <ImportPage title="Importar clientes" noun={NOUN} listPath={canRead ? '/customers' : undefined} spec={customerImport}
      preview={['fullName', 'taxId', 'primaryPhone', 'paymentTerm']}
      send={(rows, validateOnly) => send({ companyId, rows, validateOnly }).unwrap()} />
  )
}
