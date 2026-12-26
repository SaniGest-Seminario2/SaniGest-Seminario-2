import { useState } from 'react'
import { useSearchParams } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { ImportPage } from '@/features/data-import/ImportPage'
import { useGetMoneyAccountsQuery } from '@/features/movements/api/movementsApi'
import { useMovementsAccess } from '@/features/movements/model/movementsAccess'
import { MovementsGuard } from '@/features/movements/MovementsGuard'
import { NoAccessPage, NotFoundPage } from '@/pages/pages'
import { Spinner } from '@/shared/ui'
import { useImportStatementMutation } from './api/reconciliationApi'
import { statementImport } from './model/statementImport'
import { periodOf } from './model/types'

const NOUN = { singular: 'línea', plural: 'líneas' }

export function ImportStatementRoute() {
  return <MovementsGuard><ImportStatementPage /></MovementsGuard>
}

/** La cuenta va en la URL (`?account=`): cada estado de cuenta es de una. */
function ImportStatementPage() {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { canCreate } = useMovementsAccess()
  const [params] = useSearchParams()
  const { data: accounts, isLoading } = useGetMoneyAccountsQuery({ companyId })
  const [send] = useImportStatementMutation()
  const [imported, setImported] = useState<string[]>([])
  const account = accounts?.find((a) => a.id === params.get('account') && a.type !== 'CASH')
  if (!canCreate) return <NoAccessPage />
  if (isLoading) return <Spinner />
  if (!account) return <NotFoundPage />

  // Al terminar se vuelve al período del archivo, que suele ser el mes anterior.
  const listPath = `/movements/reconciliation?${new URLSearchParams({ account: account.id, ...periodOf(imported) })}`
  return (
    <ImportPage title={`Importar estado de cuenta de ${account.name}`} noun={NOUN} listPath={listPath} spec={statementImport}
      preview={['date', 'description', 'reference', 'debit', 'credit', 'amount']}
      note={<>
        Descarga el estado de cuenta en la página de tu banco y ábrelo en Excel; si es un CSV, guárdalo como libro de Excel (.xlsx). Puedes
        importar períodos que se solapan: las líneas repetidas se omiten. Importarlo no cambia tus saldos ni registra movimientos.
      </>}
      send={async (rows, validateOnly) => {
        const result = await send({ companyId, accountId: account.id, rows, validateOnly }).unwrap()
        if (!validateOnly) setImported((dates) => [...dates, ...rows.map((row) => row.date)])
        return result
      }} />
  )
}
