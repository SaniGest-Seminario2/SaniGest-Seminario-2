import { afterEach, describe, expect, it, vi } from 'vitest'
import { featureFlags } from './env'

const isMock = (name: string) => name.startsWith('mock')
const names = Object.keys(featureFlags) as (keyof typeof featureFlags)[]
/** companySettings → VITE_FEATURE_COMPANY_SETTINGS; mockCash → VITE_MOCK_CASH. */
const variableName = (name: string) => `VITE_${isMock(name) ? '' : 'FEATURE_'}${name.replace(/[A-Z]/g, (current) => `_${current}`).toUpperCase()}`

afterEach(() => vi.unstubAllEnvs())

describe('featureFlags without .env (this is how the deployed image is built)', () => {
  it.each(names)('%s: the modules that are on and the mocks off', (name) => {
    vi.stubEnv(variableName(name), '')
    // English is turned on when all the modules are translated (docs/i18n.md).
    expect(featureFlags[name]).toBe(!isMock(name) && name !== 'english')
  })

  it.each(names)('%s: obeys its variable', (name) => {
    vi.stubEnv(variableName(name), isMock(name) ? 'true' : 'false')
    expect(featureFlags[name]).toBe(isMock(name))
  })
})
