import { Link } from 'react-router'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import { DataTable, type Column } from '@/shared/ui'
import { useGetCreditNotesQuery } from './api/invoicesApi'
import { creditNotePath, type CreditNote } from './model/creditNotes'
import { ELECTRONIC_STATUS_LABELS, type InvoiceDetail } from './model/types'
import styles from './CreditNotes.module.css'

const COLUMNS: readonly Column<CreditNote>[] = [
  { key: 'number', header: 'Número', render: (n) => <Link to={creditNotePath(n)}>{n.number}</Link> },
  { key: 'ncf', header: 'NCF', render: (n) => (n.electronic ? `${n.ncf} · ${ELECTRONIC_STATUS_LABELS[n.electronic.status]}` : n.ncf) },
  { key: 'date', header: 'Fecha', render: (n) => formatBusinessDate(n.issueDate) },
  { key: 'reason', header: 'Motivo', render: (n) => n.reason },
  { key: 'total', header: 'Total', align: 'end', render: (n) => formatMoney(n.totals.total) },
]

/** Notas de crédito de una factura, de la primera a la última. */
export function CreditNotesSection({ invoice: i }: { invoice: InvoiceDetail }) {
  const { data, error, isFetching, refetch } = useGetCreditNotesQuery({ companyId: i.companyId, id: i.id })
  return (
    <section className={styles.section} aria-label="Notas de crédito">
      <h3>Notas de crédito</h3>
      <DataTable caption="Notas de crédito de la factura" columns={COLUMNS} rows={data} rowKey={(n) => n.id} loading={isFetching && !data}
        error={error} onRetry={() => void refetch()} />
    </section>
  )
}
