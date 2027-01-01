import { expect, it } from 'vitest'
import type { CompanyModule, EconomicActivity } from '@/types/company'
import { suggestModules } from './suggestedModules'

it.each<[EconomicActivity, CompanyModule[]]>([
  ['COMERCIO', ['ACCOUNTING', 'ASSISTANT', 'POS', 'WAREHOUSES']],
  ['SERVICIOS', ['ACCOUNTING', 'ASSISTANT']],
  ['MANUFACTURA', ['ACCOUNTING', 'ASSISTANT', 'WAREHOUSES', 'FIXED_ASSETS']],
  ['OTRO', ['ACCOUNTING', 'ASSISTANT']],
])('%s', (activity, expected) => {
  expect(suggestModules(activity)).toEqual(expected)
})
