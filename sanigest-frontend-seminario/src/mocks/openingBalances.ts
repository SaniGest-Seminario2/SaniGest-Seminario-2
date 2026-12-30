import { delay, http } from 'msw'
import { OPENING_BALANCE } from '@/features/shared-ledger/model/openingBalance'
import { apiBaseUrl } from '@/shared/config/env'
import { companyOf, maskedConflict, NOT_FOUND, respond } from './support'

type Party = { id: string; name: string; taxId: string | null }
type Row = { number: string; dueDate: string | null; balance: string; itbis: string | null }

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
export function openingBalanceHandlers<R extends Row>(resource: 'receivables' | 'payables', latencyMs: number, adapter: {
  partyOf: (row: R) => { taxId: string | null; name: string | null; taxIdField: string; nameField: string }
  parties: (companyId: number) => Party[]
  exists: (companyId: number, partyId: string, number: string) => boolean
  add: (companyId: number, party: Party, row: R) => void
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
      const found = rows.map((row, i) => {
        const { taxId, name, taxIdField, nameField } = adapter.partyOf(row)
        const matching = parties.filter((p) => (taxId ? p.taxId === taxId : p.name.toLowerCase() === name?.toLowerCase()))
        if (matching.length !== 1) {
          errors.push(`rows[${i}].${taxId ? taxIdField : nameField}: ${matching.length === 0 ? 'No está registrado. Regístralo antes' : 'Hay varios con este nombre'}`)
        }
        return matching[0]
      })
      if (errors.length > 0) return respond(400, false, 'Error de validación', errors.join('; '))
      const existingRows: number[] = []
      rows.forEach((row, i) => {
        if (adapter.exists(companyId, found[i].id, row.number)) existingRows.push(i)
        else if (!validateOnly) adapter.add(companyId, found[i], row)
      })
      return respond(200, true, validateOnly ? 'Archivo comprobado' : 'Importación completada',
        { newCount: rows.length - existingRows.length, existingRows })
    }),
    http.delete(`${base}/:id`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const removed = adapter.remove(companyId, String(params.id))
      if (removed === null) return respond(404, false, NOT_FOUND, null)
      return removed ? respond(200, true, `${OPENING_BALANCE} eliminado`, null) : maskedConflict()
    }),
  ]
}
