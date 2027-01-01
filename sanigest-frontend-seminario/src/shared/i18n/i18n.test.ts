import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { resources } from './index'

const variablesIn = (text: string) => [...text.matchAll(/\{\{(\w+)\}\}/g)].map((match) => match[1]).sort()

describe('translations', () => {
  const { es, en } = resources
  for (const namespace of Object.keys(es) as (keyof typeof es)[]) {
    it(`${namespace}: English has the same keys and variables, and none is empty`, () => {
      const [from, to] = [es[namespace], en[namespace]] as Record<string, string>[]
      expect(Object.keys(to).sort()).toEqual(Object.keys(from).sort())
      for (const key of Object.keys(from)) {
        expect(to[key].trim(), key).not.toBe('')
        expect(variablesIn(to[key]), key).toEqual(variablesIn(from[key]))
      }
    })
  }
})

describe('language', () => {
  const store = new Map<string, string>()
  const reload = vi.fn()
  beforeEach(() => {
    store.clear()
    vi.resetModules()
    vi.stubEnv('VITE_FEATURE_ENGLISH', 'true')
    vi.stubGlobal('localStorage', { getItem: (key: string) => store.get(key) ?? null, setItem: (key: string, value: string) => store.set(key, value) })
    vi.stubGlobal('window', { location: { reload } })
  })
  afterEach(() => {
    vi.unstubAllEnvs()
    vi.unstubAllGlobals()
    reload.mockClear()
  })

  it('without a previous choice it is Spanish', async () => {
    const { language, translator } = await import('./index')
    expect(language).toBe('es')
    expect(translator('cash')('hours', { count: 1 })).toBe('1 hora')
    expect(translator('cash')('hours', { count: 1_000_000 })).toBe('1000000 horas')
  })

  it('changes once, reloads and starts in English', async () => {
    const before = await import('./index')
    expect(before.switchLanguage('en-US')).toBe(true)
    expect(reload).toHaveBeenCalledTimes(1)
    vi.resetModules()
    const after = await import('./index')
    expect(after.translator('cash')('hours', { count: 2 })).toBe('2 hours')
    expect(after.switchLanguage('en-US')).toBe(false)
    expect(reload).toHaveBeenCalledTimes(1)
  })

  it('does not reload without a language, with an unknown one or if it cannot be saved', async () => {
    const { switchLanguage } = await import('./index')
    for (const value of ['', null, undefined, 'fr-FR']) expect(switchLanguage(value)).toBe(false)
    vi.stubGlobal('localStorage', { getItem: () => null, setItem: () => { throw new Error('blocked') } })
    expect(switchLanguage('en-US')).toBe(false)
    vi.stubGlobal('localStorage', { getItem: () => null, setItem: () => {} })
    expect(switchLanguage('en-US')).toBe(false)
    expect(reload).not.toHaveBeenCalled()
  })

  it('with the selector off it is always Spanish', async () => {
    store.set('sanigest.language', 'en-US')
    vi.stubEnv('VITE_FEATURE_ENGLISH', 'false')
    const { language, switchLanguage } = await import('./index')
    expect(language).toBe('es')
    expect(switchLanguage('en-US')).toBe(false)
  })

  it('in English the dates are still DD/MM/YYYY', async () => {
    store.set('sanigest.language', 'en-US')
    const { formatDate, formatDateTime } = await import('@/shared/lib/formatDate')
    expect(formatDate('2026-04-03T12:00:00Z')).toBe('03/04/2026')
    expect(formatDateTime('2026-04-03T22:00:00Z')).toBe('03/04/2026 6:00 PM')
  })
})
