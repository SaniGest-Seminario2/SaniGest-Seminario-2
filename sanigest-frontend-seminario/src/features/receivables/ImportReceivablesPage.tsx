import { Link } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { ImportPage } from '@/features/data-import/ImportPage'
import { NoAccessPage } from '@/pages/pages'
import { useImportOpeningReceivablesMutation } from './api/receivablesApi'
import { receivableImport } from './model/importSpec'
import { useReceivablesAccess } from './model/receivablesAccess'
import { ReceivablesGuard } from './ReceivablesGuard'

const NOUN = { singular: 'saldo por cobrar', plural: 'saldos por cobrar' }

export function ImportReceivablesRoute() {
  return <ReceivablesGuard><ImportReceivablesPage /></ReceivablesGuard>
}

function ImportReceivablesPage() {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { canImport } = useReceivablesAccess()
  const [send] = useImportOpeningReceivablesMutation()
  if (!canImport) return <NoAccessPage />
  return (
    <ImportPage title="Importar saldos por cobrar" noun={NOUN} listPath="/receivables" spec={receivableImport}
      preview={['customerTaxId', 'customerName', 'number', 'issueDate', 'dueDate', 'balance']}
      note={<>
        Registra las facturas que tus clientes ya te debían antes de usar SaniGest. Podrás cobrarlas, pero no cuentan como ventas nuevas ni
        van en el 607. Los <Link to="/customers">clientes</Link> deben estar registrados antes; indica en cada fila su cédula o RNC, o su nombre.
      </>}
      send={(rows, validateOnly) => send({ companyId, rows, validateOnly }).unwrap()} />
  )
}
