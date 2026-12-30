import { PAYMENT_METHODS, type PaymentMethod } from '@/features/shared-ledger/model/types'

export type LastAccounts = Partial<Record<PaymentMethod, string>>

const key = (companyId: number) => `sanigest.pos-accounts.${companyId}`

/** The last account used with each payment method, per company and in this browser. It is only a suggestion. */
export function readLastAccounts(companyId: number): LastAccounts {
  try {
    const saved: unknown = JSON.parse(localStorage.getItem(key(companyId)) ?? '{}')
    if (typeof saved !== 'object' || saved === null) return {}
    return Object.fromEntries(Object.entries(saved)
      .filter(([method, id]) => PAYMENT_METHODS.some((m) => m === method) && typeof id === 'string'))
  } catch {
    return {}
  }
}

export function saveLastAccount(companyId: number, method: PaymentMethod, accountId: string): void {
  try {
    localStorage.setItem(key(companyId), JSON.stringify({ ...readLastAccounts(companyId), [method]: accountId }))
  } catch {
    // Without storage, it is chosen each time.
  }
}
