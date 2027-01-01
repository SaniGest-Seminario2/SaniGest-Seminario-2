/** The last warehouse this counter sold from, per company and in this browser. It is only a suggestion. */
const storageKey = (companyId: number) => `sanigest.pos-warehouse.${companyId}`

export function readLastWarehouse(companyId: number): string {
  try {
    return localStorage.getItem(storageKey(companyId)) ?? ''
  } catch {
    return ''
  }
}

export function saveLastWarehouse(companyId: number, id: string): void {
  try {
    localStorage.setItem(storageKey(companyId), id)
  } catch {
    // Without storage, it is chosen each time.
  }
}
