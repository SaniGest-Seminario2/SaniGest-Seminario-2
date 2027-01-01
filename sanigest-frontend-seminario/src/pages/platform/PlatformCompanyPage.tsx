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

function CompanyCard({ detail: { company, legalName, email, payments }, onChange }: {
  detail: PlatformCompanyDetail
  onChange: (detail: PlatformCompanyDetail) => void
}) {
  return (
    <Panel as="article">
      <div className={styles.title}>
        <h2>{company.name}</h2>
        <PlatformStatusBadge status={company.status} />
      </div>
      <DetailList items={[
        { label: common('legalName'), value: legalName },
        { label: taxIdLabel(company.taxId), value: formatTaxId(company.taxId) },
        { label: t('contactEmail'), value: email },
        { label: t('registeredOn'), value: formatDate(company.createdAt) },
        { label: t('lastActivity'), value: formatActivity(company) },
        { label: common('plan'), value: PLAN_LABELS[company.plan] },
        ...(company.complimentary ? [{ label: t('billing'), value: t('freeForever') }] : [
          { label: company.paid ? t('periodEnd') : t('trialEnd'), value: formatDate(company.periodEnd) },
        ]),
        ...(company.complimentary || company.status === 'SUSPENDED' ? [] : [
          { label: t('becomesReadOnly'), value: company.autoRenew && company.failedRenewals === 0 ? t('ifRenewalFails') : formatDate(company.blockedAt) },
          { label: t('autoRenewal'), value: company.autoRenew ? common('yes') : common('no') },
        ]),
        ...(company.failedRenewals > 0 ? [{ label: t('declinedPayments'), value: String(company.failedRenewals) }] : []),
        { label: t('activeUsers'), value: formatUsage(company.users) },
        { label: t('invoicesThisMonth'), value: formatUsage(company.invoices) },
        { label: t('questionsThisMonth'), value: formatUsage(company.assistantQuestions) },
      ]} />
      <CompanyActions company={company} onChange={onChange} />
      <h3 className={styles.heading}>{t('lastPayments')}</h3>
      {payments.length === 0
        ? <p>{t('neverCharged')}</p>
        : <DataTable caption={t('lastPayments')} columns={PAYMENT_COLUMNS} rows={payments} rowKey={(subscriptionPayment: SubscriptionPaymentBody) => subscriptionPayment.id} />}
    </Panel>
  )
}
