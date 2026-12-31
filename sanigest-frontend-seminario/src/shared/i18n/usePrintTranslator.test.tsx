// @vitest-environment jsdom
import { renderHook } from '@testing-library/react'
import { act } from 'react'
import { afterEach, expect, it } from 'vitest'
import { setPaperLanguage } from '@/shared/i18n'
import { usePrintTranslator } from '@/shared/i18n/usePrintTranslator'

afterEach(() => setPaperLanguage(null))

const title = (options?: { taxDocument: boolean }) => renderHook(() => usePrintTranslator('documents', options)('paymentCondition')).result
const print = (event: 'beforeprint' | 'afterprint') => act(() => { window.dispatchEvent(new Event(event)) })

it("a company that works in English prints in English, except its tax documents, although the user reads in Spanish", () => {
  const [own, tax] = [title(), title({ taxDocument: true })]
  setPaperLanguage('en-US')
  expect([own.current, tax.current]).toEqual(['Condición de pago', 'Condición de pago'])
  print('beforeprint')
  expect([own.current, tax.current]).toEqual(['Payment terms', 'Condición de pago'])
  print('afterprint')
  expect(own.current).toBe('Condición de pago')

  setPaperLanguage('es-DO')
  print('beforeprint')
  expect(own.current).toBe('Condición de pago')
})
