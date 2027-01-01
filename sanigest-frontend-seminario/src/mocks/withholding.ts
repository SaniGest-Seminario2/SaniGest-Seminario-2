import { http } from 'msw'
import {
  calculateWithholding, isElectronicCompany, withholdingDefaults, type Withholding, type WithholdingRate, type WithholdingValues,
} from '@/services/shared-ledger/withholding'
import { ISR_CONCEPTS, ITBIS_CONCEPTS, type WithholdingInput } from '@/types/sharedLedger'
import { apiBaseUrl } from '@/shared/config/env'
import { companyOf, respondWith } from './mockSupport'

/** The rates of the backend's `db/withholdings.sql`. */
export const MOCK_RATES: readonly WithholdingRate[] = [
  ...(['ISR_RENT', 'ISR_FEES', 'ISR_OTHER'] as const).flatMap((concept) => [
    { concept, validFrom: '2012-01-01', rate: '10.00' }, { concept, validFrom: '2026-07-01', rate: '15.00' },
  ]),
  { concept: 'ISR_TECHNICAL', validFrom: '2012-01-01', rate: '2.00' }, { concept: 'ISR_TECHNICAL', validFrom: '2026-07-01', rate: '3.00' },
  { concept: 'ITBIS_INDIVIDUAL', validFrom: '2012-01-01', rate: '100.00' },
  { concept: 'ITBIS_PROFESSIONAL', validFrom: '2012-01-01', rate: '30.00' },
  { concept: 'ITBIS_SECURITY', validFrom: '2012-01-01', rate: '100.00' },
]

export const withholdingRatesHandler = () => http.get(`${apiBaseUrl}/companies/:companyId/withholding-rates`, ({ params, request }) => {
  const companyId = companyOf(request, params.companyId)
  return typeof companyId === 'number' ? respondWith(200, true, 'Tasas de retención obtenidas', MOCK_RATES) : companyId
})

/** The body's `withholding` → form values, to validate them with the same schema. */
export function withholdingValuesOf(raw: unknown): WithholdingValues {
  if (raw === undefined || raw === null) return withholdingDefaults()
  const withholding = raw as WithholdingInput
  return {
    withholds: true,
    withholding: {
      isrConcept: withholding.isrConcept && ISR_CONCEPTS.includes(withholding.isrConcept) ? withholding.isrConcept : '', isrBase: withholding.isrBase ?? '',
      itbisConcept: withholding.itbisConcept && ITBIS_CONCEPTS.includes(withholding.itbisConcept) ? withholding.itbisConcept : '', itbisBase: withholding.itbisBase ?? '',
    },
  }
}

type Supplier = { taxId: string | null; ncf: string | null; date: string }
/** The amounts, and what the server rejects because the rule does not allow it. */
export function mockWithhold(input: WithholdingInput | undefined, supplier: Supplier): { withholding: Withholding; errors: string[] } {
  const exempt = input?.itbisConcept !== undefined && input.itbisConcept !== 'ITBIS_INDIVIDUAL' && isElectronicCompany(supplier)
  return {
    withholding: calculateWithholding(input, MOCK_RATES, supplier.date),
    errors: exempt ? ['withholding.itbisConcept: No se retiene: es una empresa y facturó con e-CF (Norma 02-2026)'] : [],
  }
}
