import { PLAN_LABELS } from '@/types/subscription'
import { translator } from '@/shared/i18n'
import { formatTaxId } from '@/shared/lib/dominicanTaxId'
import { formatDateTime } from '@/shared/lib/formatDate'
import type { Column } from '@/components/ui'
import { PlatformStatusBadge } from './PlatformStatusBadge'
import styles from './platform.module.css'
import type { PlatformCompany, PlatformUsage } from '@/types/platform'

const t = translator('platform')
const common = translator('common')
const doc = translator('documents')

const count = new Intl.NumberFormat('en-US')

export const formatUsage = ({ used, max }: PlatformUsage) =>
  used === null ? common('notAvailable') : t('usage', { used: count.format(used), max: count.format(max) })

export const formatActivity = (company: PlatformCompany) =>
  company.lastActivity === null ? t('noActivity') : formatDateTime(company.lastActivity)

const usageColumn = (key: 'users' | 'invoices' | 'assistantQuestions', header: string): Column<PlatformCompany> => ({
  key,
  header,
  render: (company) => {
    const full = company[key].used !== null && company[key].used >= company[key].max
    return <span className={full ? styles.danger : undefined}>{formatUsage(company[key])}</span>
  },
})

export const NAME: Column<PlatformCompany> = {
  key: 'name', header: t('company'), render: (company) => <>{company.name}<span className={styles.sub}>{formatTaxId(company.taxId)}</span></>,
}
export const PLAN: Column<PlatformCompany> = {
  key: 'plan', header: common('plan'),
  render: (company) => <>{PLAN_LABELS[company.plan]}{company.complimentary && <span className={styles.sub}>{t('free')}</span>}</>,
}
export const STATUS: Column<PlatformCompany> = {
  key: 'status', header: doc('status'), render: (company) => <PlatformStatusBadge status={company.status} />,
}
export const USAGE: readonly Column<PlatformCompany>[] = [
  usageColumn('users', t('users')), usageColumn('invoices', t('monthInvoices')), usageColumn('assistantQuestions', t('monthQuestions')),
]
export const ACTIVITY: Column<PlatformCompany> = { key: 'activity', header: t('lastActivity'), render: formatActivity }
