import type { ReactNode } from 'react'
import { useLocation, useParams } from 'react-router'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { RecordStatus } from '@/components/common/RecordStatus'
import record from '@/components/common/record.module.css'
import { useSavedNotice } from '@/hooks/common/useSavedNotice'
import { translator } from '@/shared/i18n'
import { formatTaxId } from '@/shared/lib/dominicanTaxId'
import { formatDateTime } from '@/shared/lib/formatDate'
import { initials } from '@/shared/lib/initials'
import { formatMoney } from '@/shared/lib/money'
import { listPathFrom, type FromList } from '@/shared/lib/recordNavigation'
import { BackLink, Alert, DetailList, LinkButton, PageHeader, Panel, StatusBadge } from '@/components/ui'
import type { DetailItem } from '@/shared/lib/uiTypes'
import { useGetSupplierQuery } from '@/apis/suppliers/suppliersApi'
import { useSuppliersAccess } from '@/hooks/access/suppliersAccess'
import {
  creditTermLabel, SUPPLIER_CATEGORY_LABELS, SUPPLIER_PAYMENT_TERM_LABELS, SUPPLIER_STATUS_LABELS, SUPPLY_TYPE_LABELS,
  type SupplierDetail,
} from '@/types/suppliers'
import { SuppliersGuard } from '@/components/suppliers/SuppliersGuard'
import styles from './SupplierDetailPage.module.css'

const t = translator('suppliers')
const common = translator('common')
const doc = translator('documents')

const EMPTY = <span className={styles.empty}>{t('notRecorded')}</span>

export function SupplierDetailRoute() {
  const { supplierId = '' } = useParams()
  return <SuppliersGuard need="read"><SupplierDetailPage key={supplierId} id={supplierId} /></SuppliersGuard>
}

/** Same data as `#ficha-proveedor` of the mockup, grouped in sections. */
function SupplierDetailPage({ id }: { id: string }) {
  const companyId = useActiveCompanyId() as number
  const { state } = useLocation()
  const listPath = listPathFrom(state, '/suppliers')
  const saved = useSavedNotice()
  const { data, error, isFetching, refetch } = useGetSupplierQuery({ companyId, id }, { refetchOnMountOrArgChange: true })
  return (
    <>
      <PageHeader nested title={t('title')} />
      {saved && <Alert variant="success">{common('changesSaved')}</Alert>}
      {data && !error
        ? <SupplierCard supplier={data} listPath={listPath} />
        : <RecordStatus error={isFetching ? undefined : error} listPath={listPath} onRetry={() => void refetch()}
            notFoundText={t('notFound')} />}
    </>
  )
}

function contactItems(s: SupplierDetail): DetailItem[] {
  return [
    { label: t('contact'), value: s.contactName || EMPTY },
    { label: common('phone'), value: s.phone ? <a href={`tel:${s.phone.replace(/[^\d+]/g, '')}`}>{s.phone}</a> : EMPTY },
    { label: common('emailShort'), value: s.email ? <a href={`mailto:${s.email}`}>{s.email}</a> : EMPTY },
    { label: common('address'), value: s.address || EMPTY },
  ]
}

function commercialItems(s: SupplierDetail): DetailItem[] {
  const items: DetailItem[] = [
    { label: common('category'), value: s.category ? SUPPLIER_CATEGORY_LABELS[s.category] : EMPTY },
    { label: t('supplyType'), value: s.supplyType ? SUPPLY_TYPE_LABELS[s.supplyType] : EMPTY },
    { label: doc('paymentCondition'), value: s.paymentTerm ? SUPPLIER_PAYMENT_TERM_LABELS[s.paymentTerm] : EMPTY },
  ]
  // With Contado there is no term to show.
  if (s.paymentTerm && s.paymentTerm !== 'CASH') {
    items.push({ label: t('creditTerm'), value: s.creditTermDays ? creditTermLabel(s.creditTermDays) : EMPTY })
  }
  items.push({ label: common('outstandingBalance'), value: s.outstandingBalance ? formatMoney(s.outstandingBalance) : EMPTY })
  return items
}

function SupplierCard({ supplier, listPath }: { supplier: SupplierDetail; listPath: string }) {
  const { canUpdate } = useSuppliersAccess()
  const from: FromList = { from: listPath }
  return (
    <Panel as="article" className={record.panel}>
      <BackLink to={listPath} />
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
            <span>{t('taxIdValue', { taxId: formatTaxId(supplier.taxId) || t('notRecorded') })}</span>
          </div>
        </div>
        <div className={record.actions}>
          {canUpdate && <LinkButton variant="primary" to={`/suppliers/${supplier.id}/edit`} state={from}>{common('edit')}</LinkButton>}
        </div>
      </div>
      <Section title={t('contactAndLocation')}><DetailList items={contactItems(supplier)} /></Section>
      <Section title={t('businessTerms')}><DetailList items={commercialItems(supplier)} /></Section>
      <Section title={doc('remarks')}><p className={styles.notes}>{supplier.notes || EMPTY}</p></Section>
      <footer className={styles.dates}>
        {t('recordDates', { created: formatDateTime(supplier.createdAt), updated: formatDateTime(supplier.updatedAt) })}
      </footer>
    </Panel>
  )
}

function Section({ title, children }: { title: string; children: ReactNode }) {
  return <section className={styles.section}><h3>{title}</h3>{children}</section>
}
