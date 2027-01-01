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
  { key: 'number', header: doc('number'), render: (creditNote) => <Link to={creditNotePath(creditNote)}>{creditNote.number}</Link> },
  { key: 'ncf', header: 'NCF', render: (creditNote) => (creditNote.electronic ? `${creditNote.ncf} · ${ELECTRONIC_STATUS_LABELS[creditNote.electronic.status]}` : creditNote.ncf) },
  { key: 'date', header: doc('date'), render: (creditNote) => formatBusinessDate(creditNote.issueDate) },
  { key: 'reason', header: doc('reason'), render: (creditNote) => creditNote.reason },
  { key: 'total', header: doc('total'), align: 'end', render: (creditNote) => formatMoney(creditNote.totals.total) },
]

/** An invoice's credit notes, from first to last. */
export function CreditNotesSection({ invoice: receivedInvoice }: { invoice: InvoiceDetail }) {
  const { data, error, isFetching, refetch } = useGetCreditNotesQuery({ companyId: receivedInvoice.companyId, id: receivedInvoice.id })
  return (
    <section className={styles.section} aria-label={t('creditNotes')}>
      <h3>{t('creditNotes')}</h3>
      <DataTable caption={t('creditNotesOfInvoice')} columns={COLUMNS} rows={data} rowKey={(creditNote) => creditNote.id} loading={isFetching && !data}
        error={error} onRetry={() => void refetch()} />
    </section>
  )
}
