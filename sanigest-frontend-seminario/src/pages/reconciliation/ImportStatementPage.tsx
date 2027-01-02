import { useState } from 'react'
import { useSearchParams } from 'react-router'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { ImportPage } from '@/components/data-import/ImportPage'
import { accountLabel } from '@/services/shared-ledger/accountLabel'
import { useGetMoneyAccountsQuery } from '@/apis/money-accounts/moneyAccountsApi'
import { useMovementsAccess } from '@/hooks/access/movementsAccess'
import { MovementsGuard } from '@/components/movements/MovementsGuard'
import { NoAccessPage, NotFoundPage } from '@/components/common/StatusPages'
import { translator } from '@/shared/i18n'
import { Spinner } from '@/components/ui'
import { useImportStatementMutation } from '@/apis/reconciliation/reconciliationApi'
import { statementImport } from '@/services/reconciliation/statementImport'
import { periodOf } from '@/types/reconciliation'

const t = translator('reconciliation')

const NOUN = { singular: t('line'), plural: t('lineNoun') }

export function ImportStatementRoute() {
  return <MovementsGuard><ImportStatementPage /></MovementsGuard>
}

/** The account goes in the URL (`?account=`): each bank statement belongs to one. */
function ImportStatementPage() {
  const companyId = useActiveCompanyId() as number
  const { canCreate } = useMovementsAccess()
  const [params] = useSearchParams()
  const { data: accounts, isLoading } = useGetMoneyAccountsQuery({ companyId })
  const [send] = useImportStatementMutation()
  const [imported, setImported] = useState<string[]>([])
  const account = accounts?.find((account) => account.id === params.get('account') && account.type !== 'CASH')
  if (!canCreate) return <NoAccessPage />
  if (isLoading) return <Spinner />
  if (!account) return <NotFoundPage />

  // On finishing it returns to the file's period, which is usually the previous month.
  const listPath = `/movements/reconciliation?${new URLSearchParams({ account: account.id, ...periodOf(imported) })}`
  return (
    <ImportPage title={t('importTitle', { account: accountLabel(account) })} noun={NOUN} listPath={listPath} spec={statementImport}
      preview={['date', 'description', 'reference', 'debit', 'credit', 'amount']}
      note={t('importNote')}
      send={async (rows, validateOnly) => {
        const result = await send({ companyId, accountId: account.id, rows, validateOnly }).unwrap()
        if (!validateOnly) setImported((dates) => [...dates, ...rows.map((row) => row.date)])
        return result
      }} />
  )
}
