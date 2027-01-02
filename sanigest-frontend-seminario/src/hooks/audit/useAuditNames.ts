import { skipToken } from '@reduxjs/toolkit/query'
import { useGetMoneyAccountsQuery } from '@/apis/money-accounts/moneyAccountsApi'
import { useWarehouses } from '@/hooks/warehouses/useWarehouses'
import type { AuditNames } from '@/services/audit/changeTexts'
import { accountLabel } from '@/services/shared-ledger/accountLabel'
import type { AuditLogEntry } from '@/types/audit'

/** The log stores accounts and warehouses by their id, because they can be renamed: this gives their current names. */
export function useAuditNames(companyId: number, entries: readonly AuditLogEntry[]): AuditNames {
  const citesAccount = entries.some(({ documentType, changes }) => documentType === 'MONEY_ACCOUNT'
    || changes.some(({ field }) => field.toLowerCase().endsWith('accountid')))
  const { data: accounts } = useGetMoneyAccountsQuery(citesAccount ? { companyId } : skipToken)
  const { nameOf } = useWarehouses(companyId)
  return {
    warehouse: nameOf,
    account: (id) => {
      const found = accounts?.find((account) => account.id === id)
      return found ? accountLabel(found) : null
    },
  }
}
