import { useState } from 'react'
import { useLocation, useParams } from 'react-router'
import { PLAN_LABELS, type SubscriptionPaymentBody } from '@/features/subscription/model/types'
import { NotFoundPage } from '@/pages/pages'
import { getErrorMessage } from '@/shared/api'
import { formatTaxId, taxIdLabel } from '@/shared/lib/dominicanTaxId'
import { formatDate } from '@/shared/lib/formatDate'
import { listPathFrom } from '@/shared/lib/recordNavigation'
import { Alert, Button, DataTable, DetailList, LinkButton, PageHeader, Panel, TextAreaField } from '@/shared/ui'
import { CompanyActions } from './CompanyActions'
import { formatActivity, formatUsage } from './companyColumns'
import { PAYMENT_COLUMNS } from './paymentColumns'
import styles from './platform.module.css'
import { useOpenPlatformCompanyMutation } from './platformApi'
import { PlatformStatusBadge } from './PlatformStatusBadge'
import { REASON_MAX, REASON_MIN, type PlatformCompanyDetail } from './types'

const LIST = '/platform/companies'

export function PlatformCompanyRoute() {
  const { companyId = '' } = useParams()
  return /^[1-9]\d{0,14}$/.test(companyId) ? <PlatformCompanyPage key={companyId} companyId={Number(companyId)} /> : <NotFoundPage />
}

/** Pide el motivo cada vez que se entra: cada apertura queda en el registro de accesos. */
function PlatformCompanyPage({ companyId }: { companyId: number }) {
  const listPath = listPathFrom(useLocation().state, LIST)
  const [open, { data, error, isLoading }] = useOpenPlatformCompanyMutation()
  const [reason, setReason] = useState('')
  // Cada acción devuelve la ficha ya cambiada.
  const [changed, setChanged] = useState<PlatformCompanyDetail | null>(null)
  const detail = changed ?? data
  const valid = reason.trim().length >= REASON_MIN
  return (
    <>
      <PageHeader title="Ficha de la empresa" actions={<LinkButton to={listPath}>Volver al listado</LinkButton>} />
      {detail ? <CompanyCard detail={detail} onChange={setChanged} /> : (
        <Panel className={styles.reason}>
          <form onSubmit={(event) => { event.preventDefault(); if (valid) void open({ companyId, reason: reason.trim() }) }}>
            {error && <Alert variant="error">{getErrorMessage(error)}</Alert>}
            <h2>¿Por qué necesitas ver esta empresa?</h2>
            <p>Queda en el registro de accesos con tu correo y la fecha.</p>
            <TextAreaField label="Motivo" required rows={3} maxLength={REASON_MAX} value={reason}
              placeholder="Ej.: reclamó un cobro duplicado" onChange={(event) => setReason(event.target.value)} />
            <Button type="submit" loading={isLoading} disabled={!valid}>Ver ficha</Button>
          </form>
        </Panel>
      )}
    </>
  )
}

function CompanyCard({ detail: { company: c, legalName, email, payments }, onChange }: {
  detail: PlatformCompanyDetail
  onChange: (detail: PlatformCompanyDetail) => void
}) {
  return (
    <Panel as="article">
      <div className={styles.title}>
        <h2>{c.name}</h2>
        <PlatformStatusBadge status={c.status} />
      </div>
      <DetailList items={[
        { label: 'Razón social', value: legalName },
        { label: taxIdLabel(c.taxId), value: formatTaxId(c.taxId) },
        { label: 'Correo de contacto', value: email },
        { label: 'Registrada', value: formatDate(c.createdAt) },
        { label: 'Última actividad', value: formatActivity(c) },
        { label: 'Plan', value: PLAN_LABELS[c.plan] },
        ...(c.complimentary ? [{ label: 'Cobro', value: 'Sin costo: no vence ni se cobra' }] : [
          { label: c.paid ? 'Fin del periodo' : 'Fin de la prueba', value: formatDate(c.periodEnd) },
        ]),
        ...(c.complimentary || c.status === 'SUSPENDED' ? [] : [
          { label: 'Queda en solo lectura', value: c.autoRenew && c.failedRenewals === 0 ? 'Si falla la renovación' : formatDate(c.blockedAt) },
          { label: 'Renovación automática', value: c.autoRenew ? 'Sí' : 'No' },
        ]),
        ...(c.failedRenewals > 0 ? [{ label: 'Cobros rechazados', value: String(c.failedRenewals) }] : []),
        { label: 'Usuarios activos', value: formatUsage(c.users) },
        { label: 'Facturas este mes', value: formatUsage(c.invoices) },
        { label: 'Preguntas al asistente este mes', value: formatUsage(c.assistantQuestions) },
      ]} />
      <CompanyActions company={c} onChange={onChange} />
      <h3 className={styles.heading}>Últimos cobros</h3>
      {payments.length === 0
        ? <p>Todavía no se le ha cobrado.</p>
        : <DataTable caption="Últimos cobros" columns={PAYMENT_COLUMNS} rows={payments} rowKey={(p: SubscriptionPaymentBody) => p.id} />}
    </Panel>
  )
}
