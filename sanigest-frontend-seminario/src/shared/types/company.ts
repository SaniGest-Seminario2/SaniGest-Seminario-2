export type CompanyType = 'PERSONA_JURIDICA' | 'PERSONA_FISICA'
export type EconomicActivity = 'COMERCIO' | 'SERVICIOS' | 'MANUFACTURA' | 'OTRO'

export const COMPANY_TYPE_LABELS: Readonly<Record<CompanyType, string>> = {
  PERSONA_JURIDICA: 'Persona jurídica',
  PERSONA_FISICA: 'Persona física',
}

export const ECONOMIC_ACTIVITY_LABELS: Readonly<Record<EconomicActivity, string>> = {
  COMERCIO: 'Comercio',
  SERVICIOS: 'Servicios',
  MANUFACTURA: 'Manufactura',
  OTRO: 'Otra',
}

/** Cuerpo de `POST /companies`. `taxId` solo con dígitos; `legalName` vacío ⇒ el backend usa `name`. */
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
