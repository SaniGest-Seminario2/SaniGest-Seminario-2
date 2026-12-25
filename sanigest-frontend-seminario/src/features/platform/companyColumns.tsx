import { PLAN_LABELS } from '@/features/subscription/model/types'
import { formatTaxId } from '@/shared/lib/dominicanTaxId'
import { formatDateTime } from '@/shared/lib/formatDate'
import type { Column } from '@/shared/ui'
import { PlatformStatusBadge } from './PlatformStatusBadge'
import styles from './platform.module.css'
import type { PlatformCompany, PlatformUsage } from './types'

const count = new Intl.NumberFormat('en-US')

export const formatUsage = ({ used, max }: PlatformUsage) =>
  used === null ? 'No disponible' : `${count.format(used)} de ${count.format(max)}`

export const formatActivity = (company: PlatformCompany) =>
  company.lastActivity === null ? 'Sin actividad registrada' : formatDateTime(company.lastActivity)

const usage = (key: 'users' | 'invoices' | 'assistantQuestions', header: string): Column<PlatformCompany> => ({
  key,
  header,
  render: (c) => {
    const full = c[key].used !== null && c[key].used >= c[key].max
    return <span className={full ? styles.danger : undefined}>{formatUsage(c[key])}</span>
  },
})

export const NAME: Column<PlatformCompany> = {
  key: 'name', header: 'Empresa', render: (c) => <>{c.name}<span className={styles.sub}>{formatTaxId(c.taxId)}</span></>,
}
export const PLAN: Column<PlatformCompany> = {
  key: 'plan', header: 'Plan',
  render: (c) => <>{PLAN_LABELS[c.plan]}{c.complimentary && <span className={styles.sub}>Sin costo</span>}</>,
}
export const STATUS: Column<PlatformCompany> = {
  key: 'status', header: 'Estado', render: (c) => <PlatformStatusBadge status={c.status} />,
}
export const USAGE: readonly Column<PlatformCompany>[] = [
  usage('users', 'Usuarios'), usage('invoices', 'Facturas del mes'), usage('assistantQuestions', 'Preguntas del mes'),
]
export const ACTIVITY: Column<PlatformCompany> = { key: 'activity', header: 'Última actividad', render: formatActivity }
