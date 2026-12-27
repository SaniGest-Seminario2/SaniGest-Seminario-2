import { formatMoney } from '@/shared/lib/money'
import type { CashDocument, CashSessionDetail } from './model/types'
import styles from './Cash.module.css'

export const CASH_SALES_TITLE = 'Ventas de contado en efectivo'
export const CASH_REFUNDS_TITLE = 'Devoluciones en efectivo'

/** Lo que cambió el efectivo del turno sin ser un cobro. No muestra nada si no hay. */
export function CashDocuments({ session }: { session: CashSessionDetail }) {
  return (
    <>
      <Documents title={CASH_SALES_TITLE} documents={session.sales} />
      <Documents title={CASH_REFUNDS_TITLE} documents={session.refunds} />
    </>
  )
}

function Documents({ title, documents }: { title: string; documents: readonly CashDocument[] }) {
  if (documents.length === 0) return null
  return (
    <>
      <h3>{title}</h3>
      <ul className={styles.history} aria-label={title}>
        {documents.map((d) => (
          <li key={d.number}>
            <strong>{d.number}</strong>
            <span>{d.customerName}</span>
            <strong>{formatMoney(d.amount)}</strong>
          </li>
        ))}
      </ul>
    </>
  )
}
