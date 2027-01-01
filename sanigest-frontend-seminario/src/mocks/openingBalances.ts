import { delay, http } from 'msw'
import { OPENING_BALANCE } from '@/services/shared-ledger/openingBalance'
import { apiBaseUrl } from '@/shared/config/env'
import { companyOf, maskedConflict, NOT_FOUND, respondWith } from './mockSupport'

type CounterpartyRef = { id: string; name: string; taxId: string | null }
type OpeningRow = { number: string; dueDate: string | null; balance: string; itbis: string | null }

/** Removes the balance from the list: `false` if it already has payments, `null` if it is not an opening balance. */
export function removeOpening<S extends { openingBalance?: boolean; payments: readonly unknown[] }>(rows: S[], is: (row: S) => boolean): boolean | null {
  const index = rows.findIndex((row) => row.openingBalance && is(row))
  if (index < 0) return null
  if (rows[index].payments.length > 0) return false
  rows.splice(index, 1)
  return true
}

/**
 * Importing and deleting opening balances, the same in accounts receivable and payable. The form already applies each
 * field's rules; here only what the server alone knows is simulated: whether the person exists and whether the balance
 * was already there.
 */
export function openingBalanceHandlers<R extends OpeningRow>(resource: 'receivables' | 'payables', latencyMs: number, adapter: {
  partyOf: (row: R) => { taxId: string | null; name: string | null; taxIdField: string; nameField: string }
  parties: (companyId: number) => CounterpartyRef[]
  exists: (companyId: number, partyId: string, number: string) => boolean
  add: (companyId: number, party: CounterpartyRef, row: R) => void
  /** `false` if it has payments; `null` if it is not an opening balance. */
  remove: (companyId: number, id: string) => boolean | null
}) {
  const base = `${apiBaseUrl}/companies/:companyId/${resource}/opening-balances`
  return [
    http.post(`${base}/import`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const { rows, validateOnly } = await request.json() as { rows: R[]; validateOnly?: boolean }
      const parties = adapter.parties(companyId)
      const errors: string[] = []
      const found = rows.map((row, index) => {
        const { taxId, name, taxIdField, nameField } = adapter.partyOf(row)
        const matching = parties.filter((party) => (taxId ? party.taxId === taxId : party.name.toLowerCase() === name?.toLowerCase()))
        if (matching.length !== 1) {
          errors.push(`rows[${index}].${taxId ? taxIdField : nameField}: ${matching.length === 0 ? 'No está registrado. Regístralo antes' : 'Hay varios con este nombre'}`)
        }
        return matching[0]
      })
      if (errors.length > 0) return respondWith(400, false, 'Error de validación', errors.join('; '))
      const existingRows: number[] = []
      rows.forEach((row, index) => {
        if (adapter.exists(companyId, found[index].id, row.number)) existingRows.push(index)
        else if (!validateOnly) adapter.add(companyId, found[index], row)
      })
      return respondWith(200, true, validateOnly ? 'Archivo comprobado' : 'Importación completada',
        { newCount: rows.length - existingRows.length, existingRows })
    }),
    http.delete(`${base}/:id`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const removed = adapter.remove(companyId, String(params.id))
      if (removed === null) return respondWith(404, false, NOT_FOUND, null)
      return removed ? respondWith(200, true, `${OPENING_BALANCE} eliminado`, null) : maskedConflict()
    }),
  ]
}
