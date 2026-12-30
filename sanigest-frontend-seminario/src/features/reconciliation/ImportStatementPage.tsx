import { useState } from 'react'
import { useSearchParams } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { ImportPage } from '@/features/data-import/ImportPage'
import { useGetMoneyAccountsQuery } from '@/features/movements/api/movementsApi'
import { useMovementsAccess } from '@/features/movements/model/movementsAccess'
import { MovementsGuard } from '@/features/movements/MovementsGuard'
import { NoAccessPage, NotFoundPage } from '@/pages/pages'
import { translator } from '@/shared/i18n'
import { Spinner } from '@/shared/ui'
import { useImportStatementMutation } from './api/reconciliationApi'
import { statementImport } from './model/statementImport'
import { periodOf } from './model/types'

const t = translator('reconciliation')

const NOUN = { singular: t('line'), plural: t('lineNoun') }

export function ImportStatementRoute() {
  return <MovementsGuard><ImportStatementPage /></MovementsGuard>
}

/** The account goes in the URL (`?account=`): each bank statement belongs to one. */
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

  // On finishing it returns to the file's period, which is usually the previous month.
  const listPath = `/movements/reconciliation?${new URLSearchParams({ account: account.id, ...periodOf(imported) })}`
  return (
    <ImportPage title={t('importTitle', { account: account.name })} noun={NOUN} listPath={listPath} spec={statementImport}
      preview={['date', 'description', 'reference', 'debit', 'credit', 'amount']}
      note={t('importNote')}
      send={async (rows, validateOnly) => {
        const result = await send({ companyId, accountId: account.id, rows, validateOnly }).unwrap()
        if (!validateOnly) setImported((dates) => [...dates, ...rows.map((row) => row.date)])
        return result
      }} />
  )
}
