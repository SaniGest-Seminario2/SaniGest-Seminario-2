import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { usePermission, useRole } from '@/features/company/usePermission'
import { getErrorMessage } from '@/shared/api'
import { formatTaxId, taxIdLabel } from '@/shared/lib/dominicanTaxId'
import { COMPANY_TYPE_LABELS, ECONOMIC_ACTIVITY_LABELS, type CompanyType, type EconomicActivity } from '@/shared/types/company'
import { Alert, Button, DetailList, Panel, Spinner, StatusBadge, type DetailItem } from '@/shared/ui'
import { useGetCompanyQuery } from './api/teamApi'
import { TransferOwnershipSection } from './components/TransferOwnershipSection'
import styles from './team.module.css'

const CURRENCY_LABELS: Record<string, string> = { DOP: 'DOP — Peso dominicano' }

function initials(name: string): string {
  return name.split(/\s+/).filter(Boolean).slice(0, 2).map((w) => w[0]).join('').toUpperCase() || '?'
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

  // Orden de la maqueta (sin "Teléfono": el backend no lo tiene). "Tipo de empresa" sale de "Editar empresa" y va al final.
  const details: DetailItem[] = [
    { label: 'Razón social', value: company.legalName },
    { label: taxIdLabel(company.taxId), value: formatTaxId(company.taxId) },
    { label: 'Actividad económica', value: ECONOMIC_ACTIVITY_LABELS[company.economicActivity as EconomicActivity] ?? company.economicActivity },
    { label: 'Moneda', value: CURRENCY_LABELS[company.currency] ?? company.currency },
    { label: 'Dirección', value: company.address },
    { label: 'Correo', value: company.email },
    { label: 'Provincia', value: company.province },
    { label: 'Municipio', value: company.municipality },
    { label: 'Tipo de empresa', value: COMPANY_TYPE_LABELS[company.companyType as CompanyType] ?? company.companyType },
  ]

  return (
    <>
      <Panel className={styles.panel}>
        <div className={styles.companyHead}>
          <div className={styles.companyIcon} aria-hidden="true">{initials(company.name)}</div>
          <div>
            <h2>{company.name}</h2>
            <StatusBadge>Empresa activa</StatusBadge>
          </div>
          {/* Hueco de "Editar empresa": no hay endpoint de edición. */}
          <div />
        </div>
        <h3 className={styles.sectionTitle}>Información general</h3>
        <DetailList items={details} />
      </Panel>
      {isOwner && canTransfer && <TransferOwnershipSection companyId={company.id} companyName={company.name} />}
    </>
  )
}
