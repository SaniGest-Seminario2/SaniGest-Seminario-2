import { describe, expect, it } from 'vitest'
import { combine, countCombinations, splitValues } from './variants'

describe('variants of an item', () => {
  it('reads the typed values once each, without accents or case', () => {
    expect(splitValues(' S, M,,m , L')).toEqual(['S', 'M', 'L'])
    expect(splitValues('marron, Azul', ['Marrón'])).toEqual(['Azul'])
    expect(splitValues(' , ')).toEqual([])
  })

  it('combines three sizes and two colors into six', () => {
    const attributes = [{ name: 'Talla', values: ['S', 'M', 'L'] }, { name: 'Color', values: ['Rojo', 'Azul'] }]
    expect(countCombinations(attributes)).toBe(6)
    expect(combine(attributes)).toEqual([['S', 'Rojo'], ['S', 'Azul'], ['M', 'Rojo'], ['M', 'Azul'], ['L', 'Rojo'], ['L', 'Azul']])
  })

  it('has no combinations until every attribute has a value', () => {
    expect(countCombinations([])).toBe(0)
    expect(combine([])).toEqual([])
    expect(combine([{ name: 'Talla', values: ['S'] }, { name: 'Color', values: [] }])).toEqual([])
  })
})
