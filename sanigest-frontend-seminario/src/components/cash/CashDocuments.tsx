import { formatMoney } from '@/shared/lib/money'
import { CASH_SALES_TITLE, CASH_REFUNDS_TITLE } from '@/constants/cash'
import type { CashDocument, CashSessionDetail } from '@/types/cash'
import styles from './Cash.module.css'

/** What changed the shift's cash without being a collection. It shows nothing if there is none. */
export function CashDocuments({ session }: { session: CashSessionDetail }) {
  return (
    <>
      <CashDocumentList title={CASH_SALES_TITLE} documents={session.sales} />
      <CashDocumentList title={CASH_REFUNDS_TITLE} documents={session.refunds} />
    </>
  )
}

function CashDocumentList({ title, documents }: { title: string; documents: readonly CashDocument[] }) {
  if (documents.length === 0) return null
  return (
    <>
      <h3>{title}</h3>
      <ul className={styles.history} aria-label={title}>
        {documents.map((document) => (
          <li key={document.number}>
            <strong>{document.number}</strong>
            <span>{document.customerName}</span>
            <strong>{formatMoney(document.amount)}</strong>
          </li>
        ))}
      </ul>
    </>
  )
}
