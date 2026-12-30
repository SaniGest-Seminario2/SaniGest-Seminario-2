import { afterAll, expect, it, vi } from 'vitest'
import { electronicMessage } from './electronicMessage'

// The language is set when the modules load: it is chosen before the `import`s.
vi.hoisted(() => {
  vi.stubEnv('VITE_FEATURE_ENGLISH', 'true')
  vi.stubGlobal('localStorage', { getItem: () => 'en-US', setItem: () => {} })
})
afterAll(() => { vi.unstubAllEnvs(); vi.unstubAllGlobals() })

it("translates the known answers of the DGII and leaves the others as they arrive", () => {
  expect(electronicMessage('La DGII no responde. Se reintenta automáticamente')).toBe('The DGII is not responding. It retries automatically')
  expect(electronicMessage('Otro motivo')).toBe('Otro motivo')
})
