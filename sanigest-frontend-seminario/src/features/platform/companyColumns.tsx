import { PLAN_LABELS } from '@/features/subscription/model/types'
import { translator } from '@/shared/i18n'
import { formatTaxId } from '@/shared/lib/dominicanTaxId'
import { formatDateTime } from '@/shared/lib/formatDate'
import type { Column } from '@/shared/ui'
import { PlatformStatusBadge } from './PlatformStatusBadge'
import styles from './platform.module.css'
import type { PlatformCompany, PlatformUsage } from './types'

const t = translator('platform')
const common = translator('common')
const doc = translator('documents')

const count = new Intl.NumberFormat('en-US')

export const formatUsage = ({ used, max }: PlatformUsage) =>
  used === null ? common('notAvailable') : t('usage', { used: count.format(used), max: count.format(max) })

export const formatActivity = (company: PlatformCompany) =>
  company.lastActivity === null ? t('noActivity') : formatDateTime(company.lastActivity)

const usage = (key: 'users' | 'invoices' | 'assistantQuestions', header: string): Column<PlatformCompany> => ({
  key,
  header,
  render: (c) => {
    const full = c[key].used !== null && c[key].used >= c[key].max
    return <span className={full ? styles.danger : undefined}>{formatUsage(c[key])}</span>
  },
})

export const NAME: Column<PlatformCompany> = {
  key: 'name', header: t('company'), render: (c) => <>{c.name}<span className={styles.sub}>{formatTaxId(c.taxId)}</span></>,
}
export const PLAN: Column<PlatformCompany> = {
  key: 'plan', header: common('plan'),
  render: (c) => <>{PLAN_LABELS[c.plan]}{c.complimentary && <span className={styles.sub}>{t('free')}</span>}</>,
}
export const STATUS: Column<PlatformCompany> = {
  key: 'status', header: doc('status'), render: (c) => <PlatformStatusBadge status={c.status} />,
}
export const USAGE: readonly Column<PlatformCompany>[] = [
  usage('users', t('users')), usage('invoices', t('monthInvoices')), usage('assistantQuestions', t('monthQuestions')),
]
export const ACTIVITY: Column<PlatformCompany> = { key: 'activity', header: t('lastActivity'), render: formatActivity }
