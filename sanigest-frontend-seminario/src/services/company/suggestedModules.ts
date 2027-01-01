import type { CompanyModule, EconomicActivity } from '@/types/company'

const BY_ACTIVITY: Readonly<Record<EconomicActivity, readonly CompanyModule[]>> = {
  COMERCIO: ['POS', 'WAREHOUSES'],
  SERVICIOS: [],
  MANUFACTURA: ['WAREHOUSES', 'FIXED_ASSETS'],
  OTRO: [],
}
const ALWAYS: readonly CompanyModule[] = ['ACCOUNTING', 'ASSISTANT']

/** Modules that are usually needed in each activity. The user decides. */
export const suggestModules = (activity: EconomicActivity): readonly CompanyModule[] => [...ALWAYS, ...BY_ACTIVITY[activity]]
