import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { usePermission, useRole } from '@/features/company/usePermission'
import { getErrorMessage } from '@/shared/api'
import { translator } from '@/shared/i18n'
import { countryName } from '@/shared/lib/countries'
import { formatTaxId, taxIdLabel } from '@/shared/lib/dominicanTaxId'
import { initials } from '@/shared/lib/initials'
import { COMPANY_TYPE_LABELS, ECONOMIC_ACTIVITY_LABELS, type CompanyType, type EconomicActivity } from '@/shared/types/company'
import { Alert, Button, DetailList, Panel, Spinner, StatusBadge, type DetailItem } from '@/shared/ui'
import { useGetCompanyQuery } from './api/teamApi'
import { TransferOwnershipSection } from './components/TransferOwnershipSection'
import styles from './team.module.css'

const t = translator('team')
const common = translator('common')
const doc = translator('documents')

const CURRENCY_LABELS: Record<string, string> = { DOP: t('currencyDop') }

/** Read-only: the backend does not have an endpoint to edit the company yet. */
export function CompanyTab() {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { data: company, error, isLoading, refetch } = useGetCompanyQuery(companyId)
  const isOwner = useRole() === 'OWNER'
  const canTransfer = usePermission('COMPANY_OWNERSHIP_TRANSFER')

  if (isLoading) return <Spinner label={t('loadingCompany')} />
  if (error || !company) {
    return (
      <Alert variant="error">
        <p>{getErrorMessage(error)}</p>
        <Button variant="link" onClick={() => void refetch()}>{common('retry')}</Button>
      </Alert>
    )
  }

  // The mockup's order (without "Teléfono": the backend does not have it). "Tipo de empresa" comes from "Editar empresa" and goes
  // at the end.
  const details: DetailItem[] = [
    { label: common('legalName'), value: company.legalName },
    { label: taxIdLabel(company.taxId), value: formatTaxId(company.taxId) },
    { label: common('economicActivity'), value: ECONOMIC_ACTIVITY_LABELS[company.economicActivity as EconomicActivity] ?? company.economicActivity },
    { label: t('currency'), value: CURRENCY_LABELS[company.currency] ?? company.currency },
    { label: common('address'), value: company.address },
    { label: common('emailShort'), value: company.email },
    { label: common('country'), value: countryName(company.country) },
    { label: common('province'), value: company.province },
    { label: common('municipality'), value: company.municipality },
    { label: common('companyType'), value: COMPANY_TYPE_LABELS[company.companyType as CompanyType] ?? company.companyType },
  ]

  return (
    <>
      <Panel className={styles.panel}>
        <div className={styles.companyHead}>
          <div className={styles.companyIcon} aria-hidden="true">{initials(company.name)}</div>
          <div>
            <h2>{company.name}</h2>
            <StatusBadge>{t('activeCompany')}</StatusBadge>
          </div>
          {/* Gap of "Editar empresa": there is no edit endpoint. */}
          <div />
        </div>
        <h3 className={styles.sectionTitle}>{doc('generalInfo')}</h3>
        <DetailList items={details} />
      </Panel>
      {isOwner && canTransfer && <TransferOwnershipSection companyId={company.id} companyName={company.name} />}
    </>
  )
}
