import { Link } from 'react-router'
import { useInvoicesAccess } from '@/features/invoices/model/invoicesAccess'
import { featureFlags } from '@/shared/config/env'
import type { FromList } from '@/shared/lib/recordNavigation'
import styles from '@/features/shared-ledger/Ledger.module.css'

export const MOCK_LINK_HINT = 'Factura de prueba: no existe en Facturación'
export const NO_INVOICES_ACCESS = 'No tienes acceso a Facturación'

/**
 * Enlace a la ficha de la factura, con `INVOICES_READ`. Sin ese permiso, o con el mock autónomo (sus facturas
 * `FAC-9xxxxx` no existen en billing-service y el enlace llevaría a un 404), el número va sin enlace.
 */
export function InvoiceLink({ invoiceId, children, state }: { invoiceId: string; children: string; state?: FromList }) {
  const { canRead } = useInvoicesAccess()
  if (featureFlags.mockReceivables) {
    return <span className={styles.disabledLink} aria-disabled="true" title={MOCK_LINK_HINT}>{children}</span>
  }
  if (!canRead) return <>{children}</>
  return <Link to={`/invoices/${invoiceId}`} state={state}>{children}</Link>
}
