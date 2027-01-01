/// <reference types="node" />
import { readFileSync } from 'node:fs'
import { expect, it } from 'vitest'
import { resources } from '@/shared/i18n'
import { MANUAL_CATEGORIES, MOVEMENT_CATEGORIES, MOVEMENT_TAX_TYPES } from '@/types/movements'

const SERVICES = '../../../../SaniGest-Seminario-2/services'
const readJavaSource = (service: string, path: string) => readFileSync(new URL(`${SERVICES}/${service}/src/main/${path}`, import.meta.url), 'utf8')

/** The services search a category by its name and write the CSV: a name that differs from the screen's would not be found. */
it.each([
  ['billing-service', 'movements', 'movements', ''], ['catalog-service', 'products', 'products', ''],
  ['catalog-service', 'kardex', 'products', 'movement_'], ['purchasing-service', 'suppliers', 'suppliers', ''],
] as const)('%s has the same names in %s as the screens, in every language', (service, file, namespace, prefix) => {
  for (const [language, texts] of Object.entries(resources)) {
    const lines = readJavaSource(service, `resources/texts/${file}_${language}.properties`).split(/\r?\n/)
      .filter((part) => part && !part.startsWith('#') && part.startsWith(prefix))
    const shown = texts[namespace] as Record<string, string>
    expect(lines.length).toBeGreaterThan(5)
    for (const line of lines) {
      const [key, ...value] = line.split('=')
      expect(`${key}=${value.join('=')}`).toBe(`${key}=${shown[key]?.replaceAll('{{', '{').replaceAll('}}', '}')}`)
    }
  }
})

it("the taxes are billing-service's", () => {
  const source = readJavaSource('billing-service', 'java/com/sanigest/billing/enums/type/MovementTaxType.java').split('enum MovementTaxType {')[1]
  expect([...MOVEMENT_TAX_TYPES]).toEqual(source.match(/[A-Z]\w+/g))
})

it("the categories are billing-service's, and none is repeated", () => {
  const source = readJavaSource('billing-service', 'java/com/sanigest/billing/enums/category/MovementCategory.java').split('private final')[0]
  const codes = [...source.matchAll(/^ {4}([A-Z_]+)\((\w+)(?:, MovementType\.(\w+))?\)/gm)]
  expect([...MOVEMENT_CATEGORIES].sort()).toEqual(codes.map((code) => code[1]).sort())
  for (const type of ['INCOME', 'EXPENSE'] as const) {
    expect(MANUAL_CATEGORIES[type]).toEqual(codes.filter((code) => code[3] === type).map((code) => code[1]))
  }
})
