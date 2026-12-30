import { defineConfig, type PlaywrightTestConfig } from '@playwright/test'
import type { AppOptions } from './browser-tests/app.ts'

const APP_URL = 'http://localhost:3000'
const DESKTOP = { width: 1366, height: 768 }
const PHONE = { width: 390, height: 844 }

function operations(name: string, language: AppOptions['language'], viewport: typeof DESKTOP): NonNullable<PlaywrightTestConfig<AppOptions>['projects']>[number] {
  return { name, testMatch: 'operations.ts', dependencies: ['login'], use: { language, viewport, storageState: 'test-results/session.json' } }
}

/** The operations that can never fail, in a real browser and against the full stack. How to run them: browser-tests/README.md. */
export default defineConfig<AppOptions>({
  testDir: './browser-tests',
  // One at a time: they share a company, and a user can only have one cash shift open.
  workers: 1,
  retries: 0,
  forbidOnly: Boolean(process.env.CI),
  timeout: 60_000,
  expect: { timeout: 15_000 },
  reporter: [['list'], ['html', { open: 'never' }], ['junit', { outputFile: 'test-results/junit.xml' }]],
  use: {
    baseURL: APP_URL, actionTimeout: 15_000, timezoneId: 'America/Santo_Domingo', trace: 'retain-on-failure', video: 'retain-on-failure', screenshot: 'only-on-failure',
  },
  projects: [
    { name: 'login', testMatch: 'login.ts' },
    operations('desktop-es', 'es', DESKTOP),
    operations('desktop-en', 'en', DESKTOP),
    operations('phone-es', 'es', PHONE),
    operations('phone-en', 'en', PHONE),
  ],
  // The real build, not the development server. The port is the only one Keycloak accepts.
  webServer: {
    command: 'npx vite build --outDir test-dist && npx vite preview --outDir test-dist --port 3000 --strictPort',
    url: APP_URL,
    env: { VITE_FEATURE_ENGLISH: 'true' },
    reuseExistingServer: false,
    timeout: 120_000,
  },
})
