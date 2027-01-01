// @vitest-environment jsdom
import { renderHook } from '@testing-library/react'
import { act } from 'react'
import { afterEach, expect, it } from 'vitest'
import { setPaperLanguage } from '@/shared/i18n'
import { usePrintTranslator } from './usePrintTranslator'

afterEach(() => setPaperLanguage(null))

const renderTitle = (options?: { taxDocument: boolean }) => renderHook(() => usePrintTranslator('documents', options)('paymentCondition')).result
const dispatchPrint = (event: 'beforeprint' | 'afterprint') => act(() => { window.dispatchEvent(new Event(event)) })

it("a company that works in English prints in English, except its tax documents, although the user reads in Spanish", () => {
  const [own, tax] = [renderTitle(), renderTitle({ taxDocument: true })]
  setPaperLanguage('en-US')
  expect([own.current, tax.current]).toEqual(['Condición de pago', 'Condición de pago'])
  dispatchPrint('beforeprint')
  expect([own.current, tax.current]).toEqual(['Payment terms', 'Condición de pago'])
  dispatchPrint('afterprint')
  expect(own.current).toBe('Condición de pago')

  setPaperLanguage('es-DO')
  dispatchPrint('beforeprint')
  expect(own.current).toBe('Condición de pago')
})
