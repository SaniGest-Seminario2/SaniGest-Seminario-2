// @vitest-environment jsdom
import { afterEach, beforeEach, expect, it, vi } from 'vitest'

/** Las pantallas de Keycloak se piden en el idioma de la aplicación, también con el inglés apagado. */

const kc = { init: vi.fn(async () => false), login: vi.fn(async () => {}), register: vi.fn(async () => {}) }
vi.mock('keycloak-js', () => ({ default: vi.fn(function Keycloak() { return kc }) }))

const load = () => import('./keycloak')

beforeEach(() => {
  vi.resetModules()
  vi.clearAllMocks()
  localStorage.setItem('sanigest.language', 'en-US')
})
afterEach(() => {
  vi.unstubAllEnvs()
  localStorage.clear()
})

it.each([['true', 'en'], ['false', 'es']])('con VITE_FEATURE_ENGLISH=%s, Keycloak recibe el idioma %s', async (flag, locale) => {
  vi.stubEnv('VITE_FEATURE_ENGLISH', flag)
  const { initAuth } = await load()
  await initAuth({ dispatch: vi.fn() })
  expect(kc.init).toHaveBeenCalledWith(expect.objectContaining({ onLoad: 'login-required', locale }))
})

it('lo recibe en cada entrada: login, registro, código y cambio de datos', async () => {
  vi.stubEnv('VITE_FEATURE_ENGLISH', 'true')
  const auth = await load()
  await auth.signIn('login')
  await auth.signIn('register')
  await auth.login()
  await auth.loginWithCode()
  await auth.startAccountAction('UPDATE_PROFILE')
  expect(kc.register).toHaveBeenCalledWith(expect.objectContaining({ locale: 'en' }))
  expect(kc.login).toHaveBeenCalledTimes(4)
  for (const [options] of kc.login.mock.calls as unknown as [object][]) expect(options).toMatchObject({ locale: 'en' })
  expect(kc.login).toHaveBeenCalledWith(expect.objectContaining({ action: 'UPDATE_PROFILE' }))
})
