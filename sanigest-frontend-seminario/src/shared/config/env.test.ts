import { afterEach, describe, expect, it, vi } from 'vitest'
import { featureFlags } from './env'

const isMock = (name: string) => name.startsWith('mock')
const names = Object.keys(featureFlags) as (keyof typeof featureFlags)[]
/** companySettings → VITE_FEATURE_COMPANY_SETTINGS; mockCash → VITE_MOCK_CASH. */
const variable = (name: string) => `VITE_${isMock(name) ? '' : 'FEATURE_'}${name.replace(/[A-Z]/g, (c) => `_${c}`).toUpperCase()}`

afterEach(() => vi.unstubAllEnvs())

describe('featureFlags sin .env (así se construye la imagen que se despliega)', () => {
  it.each(names)('%s: los módulos encendidos y los mocks apagados', (name) => {
    vi.stubEnv(variable(name), '')
    // El inglés se enciende cuando todos los módulos estén traducidos (docs/i18n.md).
    expect(featureFlags[name]).toBe(!isMock(name) && name !== 'english')
  })

  it.each(names)('%s: obedece a su variable', (name) => {
    vi.stubEnv(variable(name), isMock(name) ? 'true' : 'false')
    expect(featureFlags[name]).toBe(isMock(name))
  })
})
