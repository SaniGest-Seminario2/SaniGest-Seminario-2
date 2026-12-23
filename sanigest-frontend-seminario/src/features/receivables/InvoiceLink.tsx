import { Link } from 'react-router'
import { featureFlags } from '@/shared/config/env'
import type { FromList } from '@/shared/lib/recordNavigation'
import styles from './Receivables.module.css'

export const MOCK_LINK_HINT = 'Factura de prueba: no existe en Facturación'

/**
 * Enlace a la ficha de la factura. Con el mock autónomo las facturas (`FAC-9xxxxx`) no existen en billing-service y
 * el enlace llevaría a un 404: se muestra deshabilitado.
 */
export function InvoiceLink({ invoiceId, children, state }: { invoiceId: string; children: string; state?: FromList }) {
  if (featureFlags.mockReceivables) {
    return <span className={styles.disabledLink} aria-disabled="true" title={MOCK_LINK_HINT}>{children}</span>
  }
  return <Link to={`/invoices/${invoiceId}`} state={state}>{children}</Link>
}
