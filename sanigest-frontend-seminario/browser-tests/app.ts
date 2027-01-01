import { expect, test as base, type Locator, type Page } from '@playwright/test'
import enCash from '../src/shared/i18n/en/cash.ts'
import enDocuments from '../src/shared/i18n/en/documents.ts'
import enCommon from '../src/shared/i18n/en/common.ts'
import enInvoices from '../src/shared/i18n/en/invoices.ts'
import enLayout from '../src/shared/i18n/en/layout.ts'
import enMovements from '../src/shared/i18n/en/movements.ts'
import enOnboarding from '../src/shared/i18n/en/onboarding.ts'
import enPayables from '../src/shared/i18n/en/payables.ts'
import enPickers from '../src/shared/i18n/en/pickers.ts'
import enPos from '../src/shared/i18n/en/pos.ts'
import enPurchases from '../src/shared/i18n/en/purchases.ts'
import enReceivables from '../src/shared/i18n/en/receivables.ts'
import esCash from '../src/shared/i18n/es/cash.ts'
import esCommon from '../src/shared/i18n/es/common.ts'
import esDocuments from '../src/shared/i18n/es/documents.ts'
import esInvoices from '../src/shared/i18n/es/invoices.ts'
import esLayout from '../src/shared/i18n/es/layout.ts'
import esMovements from '../src/shared/i18n/es/movements.ts'
import esOnboarding from '../src/shared/i18n/es/onboarding.ts'
import esPayables from '../src/shared/i18n/es/payables.ts'
import esPickers from '../src/shared/i18n/es/pickers.ts'
import esPos from '../src/shared/i18n/es/pos.ts'
import esPurchases from '../src/shared/i18n/es/purchases.ts'
import esReceivables from '../src/shared/i18n/es/receivables.ts'

const es = {
  cash: esCash, common: esCommon, documents: esDocuments, invoices: esInvoices, layout: esLayout, movements: esMovements, onboarding: esOnboarding, payables: esPayables, pickers: esPickers, pos: esPos,
  purchases: esPurchases, receivables: esReceivables,
}
const en: { [Area in keyof typeof es]: Record<keyof (typeof es)[Area], string> } = {
  cash: enCash, common: enCommon, documents: enDocuments, invoices: enInvoices, layout: enLayout, movements: enMovements, onboarding: enOnboarding, payables: enPayables, pickers: enPickers, pos: enPos,
  purchases: enPurchases, receivables: enReceivables,
}
export const COMPANY = 'Suministros Faro Este'
const TEXTS = { es, en }
type Texts = typeof en

/** A text with values that the test does not know (`Venta {{number}} registrada`), as a pattern. */
export function textPattern(text: string, values: Record<string, string> = {}): RegExp {
  const parts = text.split(/\{\{(\w+)\}\}/)
  return new RegExp(parts.map((part, index) => (index % 2 === 0 ? escapeRegExp(part) : values[part] === undefined ? '(.+?)' : escapeRegExp(values[part]))).join(''))
}
const escapeRegExp = (text: string) => text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')

export type AppOptions = { language: keyof typeof TEXTS }

/** `page` opens with the session started, in the project's language, in the company of the tests. */
export const test = base.extend<AppOptions & { texts: Texts }>({
  language: ['es', { option: true }],
  texts: async ({ language }, provide) => provide(TEXTS[language]),
  page: async ({ page, language, texts }, provide) => {
    const locale = language === 'en' ? 'en-US' : 'es-DO'
    await page.addInitScript((value) => localStorage.setItem('sanigest.language', value), locale)
    // As a user who chose this language: with none chosen, the app would go back to the company's. It is not saved, because
    // the user is the same in every project.
    await page.route(/\/users\/me(\/bootstrap)?$/, async (route) => {
      if (route.request().method() === 'OPTIONS') return route.continue()
      const response = await route.fetch()
      if (!response.ok()) return route.fulfill({ response })
      const body = (await response.json()) as { data: { locale: string } }
      return route.fulfill({ response, json: { ...body, data: { ...body.data, locale } } })
    })
    await page.goto('/')
    await page.getByRole('article', { name: COMPANY }).getByRole('button', { name: texts.onboarding.enterCompany }).click()
    await expect(page.getByRole('navigation', { name: texts.layout.path })).toBeVisible()
    await provide(page)
  },
})

/** Section of the menu where each module is. */
const SECTIONS = { pos: 'groupSell', cash: 'groupCollect', receivables: 'groupCollect', purchases: 'groupBuy', payables: 'groupBuy' } as const

/** By the menu, like a person: opening an address reloads the page, and Keycloak always returns to the home screen. */
export async function openModule(page: Page, texts: Texts, module: keyof typeof SECTIONS): Promise<void> {
  const name = texts.layout[module]
  const menu = page.getByRole('button', { name: texts.layout.menu, exact: true })
  if (await menu.isVisible()) await menu.click()
  const modules = page.getByRole('navigation', { name: texts.layout.modules })
  const section = modules.getByRole('button', { name: texts.layout[SECTIONS[module]], exact: true })
  // That of the current screen is already open.
  if (await section.getAttribute('aria-expanded') === 'false') await section.click()
  await modules.getByRole('link', { name, exact: true }).click()
  await expect(page.getByRole('heading', { level: 1, name })).toBeVisible()
}

/** The value of a row in a list of totals (`Total`, `Cambio`). */
export const totalOf = (area: Locator | Page, label: string): Locator =>
  area.getByRole('definition').and(area.locator(`dt:text-is("${label}") + dd`))
