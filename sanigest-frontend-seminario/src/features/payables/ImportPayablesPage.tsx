import { Link } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { ImportPage } from '@/features/data-import/ImportPage'
import { NoAccessPage } from '@/pages/pages'
import { useImportOpeningPayablesMutation } from './api/payablesApi'
import { payableImport } from './model/importSpec'
import { usePayablesAccess } from './model/payablesAccess'
import { PayablesGuard } from './PayablesGuard'

const NOUN = { singular: 'saldo por pagar', plural: 'saldos por pagar' }

export function ImportPayablesRoute() {
  return <PayablesGuard><ImportPayablesPage /></PayablesGuard>
}

function ImportPayablesPage() {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { canPay } = usePayablesAccess()
  const [send] = useImportOpeningPayablesMutation()
  if (!canPay) return <NoAccessPage />
  return (
    <ImportPage title="Importar saldos por pagar" noun={NOUN} listPath="/payables" spec={payableImport}
      preview={['supplierTaxId', 'supplierName', 'type', 'number', 'documentDate', 'dueDate', 'balance']}
      note={<>
        Registra las facturas que ya debías a tus proveedores antes de usar SaniGest. Podrás pagarlas, pero no cuentan como compras nuevas ni
        van en el 606. Los <Link to="/suppliers">proveedores</Link> deben estar registrados antes; indica en cada fila su cédula o RNC, o su nombre.
      </>}
      send={(rows, validateOnly) => send({ companyId, rows, validateOnly }).unwrap()} />
  )
}
