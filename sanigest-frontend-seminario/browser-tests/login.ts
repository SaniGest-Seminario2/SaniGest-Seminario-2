import { expect, test } from '@playwright/test'
import { COMPANY } from './app.ts'

const EMAIL = process.env.BROWSER_TESTS_EMAIL ?? 'browser-tests@sanigest.local'
const PASSWORD = process.env.BROWSER_TESTS_PASSWORD ?? 'SaniGestDemo2026'

test('the user signs in', async ({ page }) => {
  await page.goto('/')
  await page.locator('#username').fill(EMAIL)
  await page.locator('#password').fill(PASSWORD)
  await page.locator('#kc-login').click()
  await expect(page.getByRole('article', { name: COMPANY })).toBeVisible()
  await page.context().storageState({ path: 'test-results/session.json' })
})
