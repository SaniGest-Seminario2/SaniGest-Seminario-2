import { translator } from '@/shared/i18n'
import type { CompanyModule } from '@/types/company'

const t = translator('company')

type ModuleTexts = { name: string; description: string }

/**
 * Modules that exist, with what the user reads. The server knows others that are not built yet (accounting, payroll…): each
 * one is offered when it is added here, with its screens.
 */
export const MODULE_TEXTS: Readonly<Partial<Record<CompanyModule, ModuleTexts>>> = {
  CUSTOMERS: { name: t('module_CUSTOMERS'), description: t('moduleText_CUSTOMERS') },
  PRODUCTS: { name: t('module_PRODUCTS'), description: t('moduleText_PRODUCTS') },
  SALES: { name: t('module_SALES'), description: t('moduleText_SALES') },
  PURCHASES: { name: t('module_PURCHASES'), description: t('moduleText_PURCHASES') },
  CASH_AND_BANKS: { name: t('module_CASH_AND_BANKS'), description: t('moduleText_CASH_AND_BANKS') },
  TAXES: { name: t('module_TAXES'), description: t('moduleText_TAXES') },
  REPORTS: { name: t('module_REPORTS'), description: t('moduleText_REPORTS') },
  POS: { name: t('module_POS'), description: t('moduleText_POS') },
  WAREHOUSES: { name: t('module_WAREHOUSES'), description: t('moduleText_WAREHOUSES') },
  ASSISTANT: { name: t('module_ASSISTANT'), description: t('moduleText_ASSISTANT') },
}
