import { useState } from 'react'
import { useLocation, useParams } from 'react-router'
import { PLAN_LABELS, type SubscriptionPaymentBody } from '@/types/subscription'
import { NotFoundPage } from '@/components/common/StatusPages'
import { getErrorMessage } from '@/errors/apiError'
import { translator } from '@/shared/i18n'
import { formatTaxId, taxIdLabel } from '@/shared/lib/dominicanTaxId'
import { formatDate } from '@/shared/lib/formatDate'
import { listPathFrom } from '@/shared/lib/recordNavigation'
import { Alert, Button, DataTable, DetailList, LinkButton, PageHeader, Panel, TextAreaField } from '@/components/ui'
import { CompanyActions } from '@/components/platform/CompanyActions'
import { formatActivity, formatUsage } from '@/components/platform/companyColumns'
import { PAYMENT_COLUMNS } from '@/components/platform/paymentColumns'
import styles from '@/components/platform/platform.module.css'
import { useOpenPlatformCompanyMutation } from '@/apis/platform/platformApi'
import { PlatformStatusBadge } from '@/components/platform/PlatformStatusBadge'
import { REASON_MAX, REASON_MIN, type PlatformCompanyDetail } from '@/types/platform'

const t = translator('platform')
const common = translator('common')
const doc = translator('documents')

const LIST = '/platform/companies'

export function PlatformCompanyRoute() {
  const { companyId = '' } = useParams()
  return /^[1-9]\d{0,14}$/.test(companyId) ? <PlatformCompanyPage key={companyId} companyId={Number(companyId)} /> : <NotFoundPage />
}

/** Asks for the reason each time it is entered: each opening stays in the access log. */
function PlatformCompanyPage({ companyId }: { companyId: number }) {
  const listPath = listPathFrom(useLocation().state, LIST)
  const [open, { data, error, isLoading }] = useOpenPlatformCompanyMutation()
  const [reason, setReason] = useState('')
  // Each action returns the record already changed.
  const [changed, setChanged] = useState<PlatformCompanyDetail | null>(null)
  const detail = changed ?? data
  const valid = reason.trim().length >= REASON_MIN
  return (
    <>
      <PageHeader title={t('companyRecord')} actions={<LinkButton to={listPath}>{common('backToList')}</LinkButton>} />
      {detail ? <CompanyCard detail={detail} onChange={setChanged} /> : (
        <Panel className={styles.reason}>
          <form onSubmit={(event) => { event.preventDefault(); if (valid) void open({ companyId, reason: reason.trim() }) }}>
            {error && <Alert variant="error">{getErrorMessage(error)}</Alert>}
            <h2>{t('whyOpen')}</h2>
            <p>{t('whyOpenText')}</p>
            <TextAreaField label={doc('reason')} required rows={3} maxLength={REASON_MAX} value={reason}
              placeholder={t('openExample')} onChange={(event) => setReason(event.target.value)} />
            <Button type="submit" loading={isLoading} disabled={!valid}>{common('viewRecord')}</Button>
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
        { label: common('legalName'), value: legalName },
        { label: taxIdLabel(c.taxId), value: formatTaxId(c.taxId) },
        { label: t('contactEmail'), value: email },
        { label: t('registeredOn'), value: formatDate(c.createdAt) },
        { label: t('lastActivity'), value: formatActivity(c) },
        { label: common('plan'), value: PLAN_LABELS[c.plan] },
        ...(c.complimentary ? [{ label: t('billing'), value: t('freeForever') }] : [
          { label: c.paid ? t('periodEnd') : t('trialEnd'), value: formatDate(c.periodEnd) },
        ]),
        ...(c.complimentary || c.status === 'SUSPENDED' ? [] : [
          { label: t('becomesReadOnly'), value: c.autoRenew && c.failedRenewals === 0 ? t('ifRenewalFails') : formatDate(c.blockedAt) },
          { label: t('autoRenewal'), value: c.autoRenew ? common('yes') : common('no') },
        ]),
        ...(c.failedRenewals > 0 ? [{ label: t('declinedPayments'), value: String(c.failedRenewals) }] : []),
        { label: t('activeUsers'), value: formatUsage(c.users) },
        { label: t('invoicesThisMonth'), value: formatUsage(c.invoices) },
        { label: t('questionsThisMonth'), value: formatUsage(c.assistantQuestions) },
      ]} />
      <CompanyActions company={c} onChange={onChange} />
      <h3 className={styles.heading}>{t('lastPayments')}</h3>
      {payments.length === 0
        ? <p>{t('neverCharged')}</p>
        : <DataTable caption={t('lastPayments')} columns={PAYMENT_COLUMNS} rows={payments} rowKey={(p: SubscriptionPaymentBody) => p.id} />}
    </Panel>
  )
}
