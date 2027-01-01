import { Link } from 'react-router'
import { translator } from '@/shared/i18n'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import { DataTable, type Column } from '@/components/ui'
import { useGetCreditNotesQuery } from '@/apis/invoices/invoicesApi'
import { creditNotePath, type CreditNote } from '@/services/invoices/creditNotes'
import { ELECTRONIC_STATUS_LABELS, type InvoiceDetail } from '@/types/invoices'
import styles from './CreditNotes.module.css'

const t = translator('invoices')
const doc = translator('documents')

const COLUMNS: readonly Column<CreditNote>[] = [
  { key: 'number', header: doc('number'), render: (n) => <Link to={creditNotePath(n)}>{n.number}</Link> },
  { key: 'ncf', header: 'NCF', render: (n) => (n.electronic ? `${n.ncf} · ${ELECTRONIC_STATUS_LABELS[n.electronic.status]}` : n.ncf) },
  { key: 'date', header: doc('date'), render: (n) => formatBusinessDate(n.issueDate) },
  { key: 'reason', header: doc('reason'), render: (n) => n.reason },
  { key: 'total', header: doc('total'), align: 'end', render: (n) => formatMoney(n.totals.total) },
]

/** An invoice's credit notes, from first to last. */
export function CreditNotesSection({ invoice: i }: { invoice: InvoiceDetail }) {
  const { data, error, isFetching, refetch } = useGetCreditNotesQuery({ companyId: i.companyId, id: i.id })
  return (
    <section className={styles.section} aria-label={t('creditNotes')}>
      <h3>{t('creditNotes')}</h3>
      <DataTable caption={t('creditNotesOfInvoice')} columns={COLUMNS} rows={data} rowKey={(n) => n.id} loading={isFetching && !data}
        error={error} onRetry={() => void refetch()} />
    </section>
  )
}
