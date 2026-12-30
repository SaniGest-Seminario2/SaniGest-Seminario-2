import { translator } from '@/shared/i18n'

const t = translator('common')

export type CompanyType = 'PERSONA_JURIDICA' | 'PERSONA_FISICA'
export type EconomicActivity = 'COMERCIO' | 'SERVICIOS' | 'MANUFACTURA' | 'OTRO'

export const COMPANY_TYPE_LABELS: Readonly<Record<CompanyType, string>> = {
  PERSONA_JURIDICA: t('companyType_PERSONA_JURIDICA'),
  PERSONA_FISICA: t('companyType_PERSONA_FISICA'),
}

export const ECONOMIC_ACTIVITY_LABELS: Readonly<Record<EconomicActivity, string>> = {
  COMERCIO: t('activity_COMERCIO'),
  SERVICIOS: t('activity_SERVICIOS'),
  MANUFACTURA: t('activity_MANUFACTURA'),
  OTRO: t('activity_OTRO'),
}

/** Body of `POST /companies`. `taxId` with digits only; empty `legalName` ⇒ the backend uses `name`. */
export type CreateCompanyRequest = {
  name: string
  legalName: string
  taxId: string
  companyType: CompanyType
  economicActivity: EconomicActivity
  email: string
  province: string
  municipality: string
  currency: string
  address: string
}

export type CompanyBody = CreateCompanyRequest & { id: number; ownerId: string }
