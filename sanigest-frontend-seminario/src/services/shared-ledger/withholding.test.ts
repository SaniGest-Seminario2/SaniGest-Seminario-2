import { describe, expect, it } from 'vitest'
import { proposedBases } from '@/schemas/payables'
import { MOCK_RATES } from '@/mocks/withholding'
import {
  calculateWithholding, itbisConceptsFor, overBase, rateOn, refundableAmount, toWithholding, withholdingDefaults, withholdingIssues,
} from './withholding'

const valuesOf = (withholding: Partial<ReturnType<typeof withholdingDefaults>['withholding']>) =>
  ({ withholds: true, withholding: { ...withholdingDefaults().withholding, ...withholding } })

describe('rates', () => {
  it('the one on the payment date applies', () => {
    expect(rateOn(MOCK_RATES, 'ISR_FEES', '2026-06-30')).toBe('10.00')
    expect(rateOn(MOCK_RATES, 'ISR_FEES', '2026-07-01')).toBe('15.00')
    expect(rateOn(MOCK_RATES, 'ISR_FEES', '2011-12-31')).toBeNull()
  })

  it('amount rounded to cents', () => {
    const { isr, itbis } = calculateWithholding({ isrConcept: 'ISR_FEES', isrBase: '333.33', itbisConcept: 'ITBIS_PROFESSIONAL', itbisBase: '60.00' }, MOCK_RATES, '2026-12-01')
    expect(isr).toEqual({ concept: 'ISR_FEES', rate: '15.00', base: '333.33', amount: '50.00' })
    expect(itbis?.amount).toBe('18.00')
  })
})

describe('Norma 02-2026', () => {
  const company = { taxId: '131000009', ncf: 'E310000000001', date: '2026-09-16' }
  it('a company with e-CF has no ITBIS withheld for services from 16/09/2026', () => {
    expect(itbisConceptsFor(company)).toEqual(['ITBIS_INDIVIDUAL'])
    for (const other of [{ date: '2026-09-15' }, { ncf: 'B0100000001' }, { ncf: null }, { taxId: '00100000001' }, { taxId: null }]) {
      expect(itbisConceptsFor({ ...company, ...other })).toHaveLength(3)
    }
  })
})

describe('form', () => {
  const available = { isr: '100.00', itbis: '18.00' }
  it('requires a tax, and a base greater than 0 within what is left', () => {
    expect(withholdingIssues(withholdingDefaults(), available)).toEqual([])
    expect(withholdingIssues(valuesOf({}), available)[0].path).toBe('withholding.isrConcept')
    expect(withholdingIssues(valuesOf({}), { ...available, isr: '0.00' })[0].path).toBe('withholding.itbisConcept')
    expect(withholdingIssues(valuesOf({ isrConcept: 'ISR_RENT', isrBase: '100.00' }), available)).toEqual([])
    expect(withholdingIssues(valuesOf({ isrConcept: 'ISR_RENT', isrBase: '100.01', itbisConcept: 'ITBIS_SECURITY' }), available))
      .toEqual([{ path: 'withholding.isrBase', message: overBase('100.00') }, { path: 'withholding.itbisBase', message: 'Debe ser mayor que 0' }])
  })

  it('only the tax being withheld is sent', () => {
    expect(toWithholding(valuesOf({ isrConcept: 'ISR_RENT', isrBase: '100.00', itbisBase: '5.00' }))).toEqual({ isrConcept: 'ISR_RENT', isrBase: '100.00' })
    expect(toWithholding(withholdingDefaults())).toBeUndefined()
  })
})

describe('proposed base', () => {
  const payable = {
    total: '118.00', credited: '0.00', debited: '0.00', payments: [],
    withholdable: { isrBase: '100.00', itbisBase: '18.00', isrConcept: null, supplierTaxId: null },
  }
  it('proportional to what is paid; the last payment takes the rounding', () => {
    expect(proposedBases(payable, '118.00')).toEqual({ isr: '100.00', itbis: '18.00' })
    expect(proposedBases(payable, '39.33')).toEqual({ isr: '33.33', itbis: '6.00' })
    expect(proposedBases(payable, '')).toEqual({ isr: '0.00', itbis: '0.00' })
    const withheld = { isr: { concept: 'ISR_FEES' as const, rate: '15.00', base: '66.66', amount: '10.00' }, itbis: null }
    const payments = [{ withholding: withheld }] as Parameters<typeof proposedBases>[0]['payments']
    expect(proposedBases({ ...payable, payments, withholdable: { ...payable.withholdable, isrBase: '33.34' } }, '39.34').isr).toBe('33.34')
  })
})

describe('refund from a note', () => {
  it('never more money than was moved', () => {
    const width = { isrWithheld: '15.00', itbisWithheld: '18.00' }
    expect(refundableAmount('118.00', '118.00', width)).toBe('85.00')
    expect(refundableAmount('50.00', '118.00', width)).toBe('50.00')
    expect(refundableAmount('33.00', '33.00', width)).toBe('0.00')
  })
})
