import { describe, expect, it } from 'vitest'
import { proposedBases } from '@/features/payables/model/schemas'
import { MOCK_RATES } from '@/mocks/withholding'
import {
  calculateWithholding, itbisConceptsFor, overBase, rateOn, refundable, toWithholding, withholdingDefaults, withholdingIssues,
} from './withholding'

const values = (withholding: Partial<ReturnType<typeof withholdingDefaults>['withholding']>) =>
  ({ withholds: true, withholding: { ...withholdingDefaults().withholding, ...withholding } })

describe('tasas', () => {
  it('rige la de la fecha del pago', () => {
    expect(rateOn(MOCK_RATES, 'ISR_FEES', '2026-06-30')).toBe('10.00')
    expect(rateOn(MOCK_RATES, 'ISR_FEES', '2026-07-01')).toBe('15.00')
    expect(rateOn(MOCK_RATES, 'ISR_FEES', '2011-12-31')).toBeNull()
  })

  it('importe redondeado a centavos', () => {
    const { isr, itbis } = calculateWithholding({ isrConcept: 'ISR_FEES', isrBase: '333.33', itbisConcept: 'ITBIS_PROFESSIONAL', itbisBase: '60.00' }, MOCK_RATES, '2026-12-01')
    expect(isr).toEqual({ concept: 'ISR_FEES', rate: '15.00', base: '333.33', amount: '50.00' })
    expect(itbis?.amount).toBe('18.00')
  })
})

describe('Norma 02-2026', () => {
  const company = { taxId: '131000009', ncf: 'E310000000001', date: '2026-09-16' }
  it('a una empresa con e-CF no se le retiene ITBIS por servicios desde el 16/09/2026', () => {
    expect(itbisConceptsFor(company)).toEqual(['ITBIS_INDIVIDUAL'])
    for (const other of [{ date: '2026-09-15' }, { ncf: 'B0100000001' }, { ncf: null }, { taxId: '00100000001' }, { taxId: null }]) {
      expect(itbisConceptsFor({ ...company, ...other })).toHaveLength(3)
    }
  })
})

describe('formulario', () => {
  const available = { isr: '100.00', itbis: '18.00' }
  it('exige un impuesto, y una base mayor que 0 dentro de lo que falta', () => {
    expect(withholdingIssues(withholdingDefaults(), available)).toEqual([])
    expect(withholdingIssues(values({}), available)[0].path).toBe('withholding.isrConcept')
    expect(withholdingIssues(values({ isrConcept: 'ISR_RENT', isrBase: '100.00' }), available)).toEqual([])
    expect(withholdingIssues(values({ isrConcept: 'ISR_RENT', isrBase: '100.01', itbisConcept: 'ITBIS_SECURITY' }), available))
      .toEqual([{ path: 'withholding.isrBase', message: overBase('100.00') }, { path: 'withholding.itbisBase', message: 'Debe ser mayor que 0' }])
  })

  it('solo se envía el impuesto que se retiene', () => {
    expect(toWithholding(values({ isrConcept: 'ISR_RENT', isrBase: '100.00', itbisBase: '5.00' }))).toEqual({ isrConcept: 'ISR_RENT', isrBase: '100.00' })
    expect(toWithholding(withholdingDefaults())).toBeUndefined()
  })
})

describe('base propuesta', () => {
  const payable = {
    total: '118.00', credited: '0.00', debited: '0.00', payments: [],
    withholdable: { isrBase: '100.00', itbisBase: '18.00', isrConcept: null, supplierTaxId: null },
  }
  it('proporcional a lo que se paga; el último pago se lleva el redondeo', () => {
    expect(proposedBases(payable, '118.00')).toEqual({ isr: '100.00', itbis: '18.00' })
    expect(proposedBases(payable, '39.33')).toEqual({ isr: '33.33', itbis: '6.00' })
    expect(proposedBases(payable, '')).toEqual({ isr: '0.00', itbis: '0.00' })
    const withheld = { isr: { concept: 'ISR_FEES' as const, rate: '15.00', base: '66.66', amount: '10.00' }, itbis: null }
    const payments = [{ withholding: withheld }] as Parameters<typeof proposedBases>[0]['payments']
    expect(proposedBases({ ...payable, payments, withholdable: { ...payable.withholdable, isrBase: '33.34' } }, '39.34').isr).toBe('33.34')
  })
})

describe('devolución por una nota', () => {
  it('nunca más dinero del que se movió', () => {
    const w = { isrWithheld: '15.00', itbisWithheld: '18.00' }
    expect(refundable('118.00', '118.00', w)).toBe('85.00')
    expect(refundable('50.00', '118.00', w)).toBe('50.00')
    expect(refundable('33.00', '33.00', w)).toBe('0.00')
  })
})
