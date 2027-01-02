import { Link } from 'react-router'
import { useInvoicesAccess } from '@/hooks/access/invoicesAccess'
import { featureFlags } from '@/shared/config/env'
import type { FromList } from '@/shared/lib/recordNavigation'
import styles from '@/components/shared-ledger/Ledger.module.css'
import { MOCK_LINK_HINT } from '@/constants/receivables'

/**
 * Link to the invoice's record, with `INVOICES_READ`. Without that permission, or with the standalone mock
 * (its `FAC-9xxxxx` invoices do not exist in billing-service and the link would lead to a 404), the number
 * goes without a link.
 */
export function InvoiceLink({ invoiceId, children, state }: { invoiceId: string; children: string; state?: FromList }) {
  const { canRead } = useInvoicesAccess()
  if (featureFlags.mockReceivables) {
    return <span className={styles.disabledLink} aria-disabled="true" title={MOCK_LINK_HINT}>{children}</span>
  }
  if (!canRead) return <>{children}</>
  return <Link to={`/invoices/${invoiceId}`} state={state}>{children}</Link>
}
