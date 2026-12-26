import { http } from 'msw'
import {
  calculateWithholding, isElectronicCompany, ISR_CONCEPTS, ITBIS_CONCEPTS, withholdingDefaults, type Withholding, type WithholdingInput,
  type WithholdingRate, type WithholdingValues,
} from '@/features/shared-ledger/model/withholding'
import { apiBaseUrl } from '@/shared/config/env'
import { companyOf, respond } from './support'

/** Las tasas de `db/withholdings.sql` del backend. */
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
  return typeof companyId === 'number' ? respond(200, true, 'Tasas de retención obtenidas', MOCK_RATES) : companyId
})

/** `withholding` del cuerpo → valores del formulario, para validarlos con el mismo esquema. */
export function withholdingValuesOf(raw: unknown): WithholdingValues {
  if (raw === undefined || raw === null) return withholdingDefaults()
  const w = raw as WithholdingInput
  return {
    withholds: true,
    withholding: {
      isrConcept: w.isrConcept && ISR_CONCEPTS.includes(w.isrConcept) ? w.isrConcept : '', isrBase: w.isrBase ?? '',
      itbisConcept: w.itbisConcept && ITBIS_CONCEPTS.includes(w.itbisConcept) ? w.itbisConcept : '', itbisBase: w.itbisBase ?? '',
    },
  }
}

type Supplier = { taxId: string | null; ncf: string | null; date: string }
/** Los importes, y lo que el servidor rechaza porque la norma no lo permite. */
export function mockWithhold(input: WithholdingInput | undefined, supplier: Supplier): { withholding: Withholding; errors: string[] } {
  const exempt = input?.itbisConcept !== undefined && input.itbisConcept !== 'ITBIS_INDIVIDUAL' && isElectronicCompany(supplier)
  return {
    withholding: calculateWithholding(input, MOCK_RATES, supplier.date),
    errors: exempt ? ['withholding.itbisConcept: No se retiene: es una empresa y facturó con e-CF (Norma 02-2026)'] : [],
  }
}
