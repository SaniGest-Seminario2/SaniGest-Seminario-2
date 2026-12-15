import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { usePermission, useRole } from '@/features/company/usePermission'
import { getErrorMessage } from '@/shared/api'
import { formatTaxId } from '@/shared/lib/formatTaxId'
import { COMPANY_TYPE_LABELS, ECONOMIC_ACTIVITY_LABELS, type CompanyType, type EconomicActivity } from '@/shared/types/company'
import { Alert, Button, Panel, Spinner } from '@/shared/ui'
import { useGetCompanyQuery } from './api/teamApi'
import { TransferOwnershipSection } from './components/TransferOwnershipSection'
import styles from './team.module.css'

const CURRENCY_LABELS: Record<string, string> = { DOP: 'DOP — Peso dominicano' }

function initials(name: string): string {
  return name.split(/\s+/).filter(Boolean).slice(0, 2).map((w) => w[0]).join('').toUpperCase() || '?'
}

function orDash(value: string | null | undefined): string {
  return value?.trim() ? value : '—'
}

/** Solo lectura: el backend aún no tiene un endpoint para editar la empresa. */
export function CompanyTab() {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { data: company, error, isLoading, refetch } = useGetCompanyQuery(companyId)
  const isOwner = useRole() === 'OWNER'
  const canTransfer = usePermission('COMPANY_OWNERSHIP_TRANSFER')

  if (isLoading) return <Spinner label="Cargando empresa…" />
  if (error || !company) {
    return (
      <Alert variant="error">
        <p>{getErrorMessage(error)}</p>
        <Button variant="link" onClick={() => void refetch()}>Reintentar</Button>
      </Alert>
    )
  }

  const details: [string, string][] = [
    ['Razón social', orDash(company.legalName)],
    ['RNC o cédula', formatTaxId(company.taxId)],
    ['Tipo de empresa', COMPANY_TYPE_LABELS[company.companyType as CompanyType] ?? company.companyType],
    ['Actividad económica', ECONOMIC_ACTIVITY_LABELS[company.economicActivity as EconomicActivity] ?? company.economicActivity],
    ['Correo', orDash(company.email)],
    ['Provincia', orDash(company.province)],
    ['Municipio', orDash(company.municipality)],
    ['Moneda', CURRENCY_LABELS[company.currency] ?? company.currency],
    ['Dirección', orDash(company.address)],
  ]

  return (
    <>
      <Panel>
        <div className={styles.companyHead}>
          <div className={styles.companyIcon} aria-hidden="true">{initials(company.name)}</div>
          <div>
            <h2>{company.name}</h2>
            <p>{orDash(company.legalName)}</p>
          </div>
        </div>
        <h3 className={styles.sectionTitle}>Información general</h3>
        <dl className={styles.details}>
          {details.map(([label, value]) => (
            <div key={label}><dt>{label}</dt><dd>{value}</dd></div>
          ))}
        </dl>
      </Panel>
      {isOwner && canTransfer && <TransferOwnershipSection companyId={company.id} companyName={company.name} />}
    </>
  )
}
