import type { ReactNode } from 'react'
import { useLocation, useParams } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { RecordStatus } from '@/shared/components/RecordStatus'
import record from '@/shared/components/record.module.css'
import { useSavedNotice } from '@/shared/hooks/useSavedNotice'
import { formatTaxId } from '@/shared/lib/dominicanTaxId'
import { formatDateTime } from '@/shared/lib/formatDate'
import { initials } from '@/shared/lib/initials'
import { formatMoney } from '@/shared/lib/money'
import { listPathFrom, type FromList } from '@/shared/lib/recordNavigation'
import { Alert, DetailList, LinkButton, PageHeader, Panel, StatusBadge, type DetailItem } from '@/shared/ui'
import { useGetSupplierQuery } from './api/suppliersApi'
import { useSuppliersAccess } from './model/suppliersAccess'
import {
  creditTermLabel, SUPPLIER_CATEGORY_LABELS, SUPPLIER_PAYMENT_TERM_LABELS, SUPPLIER_STATUS_LABELS, SUPPLY_TYPE_LABELS,
  type SupplierDetail,
} from './model/types'
import { SuppliersGuard } from './SuppliersGuard'
import styles from './SupplierDetailPage.module.css'

const EMPTY = <span className={styles.empty}>No registrado</span>

export function SupplierDetailRoute() {
  const { supplierId = '' } = useParams()
  return <SuppliersGuard need="read"><SupplierDetailPage key={supplierId} id={supplierId} /></SuppliersGuard>
}

/** Mismos datos que `#ficha-proveedor` de la maqueta, agrupados en secciones. */
function SupplierDetailPage({ id }: { id: string }) {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { state } = useLocation()
  const listPath = listPathFrom(state, '/suppliers')
  const saved = useSavedNotice()
  const { data, error, isFetching, refetch } = useGetSupplierQuery({ companyId, id }, { refetchOnMountOrArgChange: true })
  return (
    <>
      <PageHeader title="Proveedores" description="Consulta la información de proveedores." />
      {saved && <Alert variant="success">Cambios guardados</Alert>}
      {data && !error
        ? <SupplierCard supplier={data} listPath={listPath} />
        : <RecordStatus error={isFetching ? undefined : error} listPath={listPath} onRetry={() => void refetch()}
            notFoundText="Este proveedor no existe o ya no está disponible." />}
    </>
  )
}

function contactItems(s: SupplierDetail): DetailItem[] {
  return [
    { label: 'Contacto', value: s.contactName || EMPTY },
    { label: 'Teléfono', value: s.phone ? <a href={`tel:${s.phone.replace(/[^\d+]/g, '')}`}>{s.phone}</a> : EMPTY },
    { label: 'Correo', value: s.email ? <a href={`mailto:${s.email}`}>{s.email}</a> : EMPTY },
    { label: 'Dirección', value: s.address || EMPTY },
  ]
}

function commercialItems(s: SupplierDetail): DetailItem[] {
  const items: DetailItem[] = [
    { label: 'Categoría', value: s.category ? SUPPLIER_CATEGORY_LABELS[s.category] : EMPTY },
    { label: 'Tipo de suministro', value: s.supplyType ? SUPPLY_TYPE_LABELS[s.supplyType] : EMPTY },
    { label: 'Condición de pago', value: s.paymentTerm ? SUPPLIER_PAYMENT_TERM_LABELS[s.paymentTerm] : EMPTY },
  ]
  // Con Contado no hay plazo que mostrar.
  if (s.paymentTerm && s.paymentTerm !== 'CASH') {
    items.push({ label: 'Plazo de crédito', value: s.creditTermDays ? creditTermLabel(s.creditTermDays) : EMPTY })
  }
  items.push({ label: 'Balance pendiente', value: s.outstandingBalance ? formatMoney(s.outstandingBalance) : EMPTY })
  return items
}

function SupplierCard({ supplier, listPath }: { supplier: SupplierDetail; listPath: string }) {
  const { canUpdate } = useSuppliersAccess()
  const from: FromList = { from: listPath }
  return (
    <Panel as="article" className={record.panel}>
      <div className={styles.head}>
        <div className={styles.icon} aria-hidden="true">{initials(supplier.name)}</div>
        <div className={styles.identity}>
          <h2>{supplier.name}</h2>
          <div className={styles.meta}>
            {supplier.status && (
              <StatusBadge variant={supplier.status === 'ACTIVE' ? 'success' : 'neutral'}>
                {SUPPLIER_STATUS_LABELS[supplier.status]}
              </StatusBadge>
            )}
            <span>RNC o cédula: {formatTaxId(supplier.taxId) || EMPTY}</span>
          </div>
        </div>
        <div className={record.actions}>
          {canUpdate && <LinkButton variant="primary" to={`/suppliers/${supplier.id}/edit`} state={from}>Editar</LinkButton>}
          <LinkButton to={listPath}>Volver al listado</LinkButton>
        </div>
      </div>
      <Section title="Contacto y ubicación"><DetailList items={contactItems(supplier)} /></Section>
      <Section title="Condiciones comerciales"><DetailList items={commercialItems(supplier)} /></Section>
      <Section title="Observaciones"><p className={styles.notes}>{supplier.notes || EMPTY}</p></Section>
      <footer className={styles.dates}>
        Registrado: {formatDateTime(supplier.createdAt)} · Última actualización: {formatDateTime(supplier.updatedAt)}
      </footer>
    </Panel>
  )
}

function Section({ title, children }: { title: string; children: ReactNode }) {
  return <section className={styles.section}><h3>{title}</h3>{children}</section>
}
