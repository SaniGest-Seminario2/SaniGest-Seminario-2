import { QRCodeSVG } from 'qrcode.react'
import { useState } from 'react'
import { useCustomersAccess } from '@/features/customers/model/customersAccess'
import { getErrorMessage } from '@/shared/api'
import { formatDateTime } from '@/shared/lib/formatDate'
import { Actions, Alert, Button, ConfirmDialog, LinkButton } from '@/shared/ui'
import { useGetInvoiceQuery, useResendElectronicInvoiceMutation } from './api/invoicesApi'
import { ElectronicStatusBadge } from './ElectronicStatusBadge'
import type { ElectronicInvoice, InvoiceDetail } from './model/types'
import styles from './InvoiceDetailPage.module.css'

export const NO_FISCAL_VALUE = 'Factura de prueba, sin validez fiscal'
const POLL_MS = 3000
const isWaiting = (e: ElectronicInvoice) => e.status === 'PENDING' || e.status === 'IN_PROCESS'

/** Estado ante la DGII, reenvío de una rechazada y sello (QR y código) de la factura impresa. */
export function ElectronicSection({ invoice, electronic, canResend }: {
  invoice: InvoiceDetail; electronic: ElectronicInvoice; canResend: boolean
}) {
  const key = { companyId: invoice.companyId, id: invoice.id }
  // La respuesta llega en segundo plano: se consulta la ficha hasta tenerla.
  useGetInvoiceQuery(key, { pollingInterval: isWaiting(electronic) ? POLL_MS : 0 })
  const [resend, { isLoading, error }] = useResendElectronicInvoiceMutation()
  const { canUpdate: canUpdateCustomer } = useCustomersAccess()
  const [confirming, setConfirming] = useState(false)
  const rejected = electronic.status === 'REJECTED'
  return (
    <section className={styles.electronic} aria-label="Factura electrónica">
      {electronic.simulated && <p className={styles.simulated}>{NO_FISCAL_VALUE}</p>}
      <div className={styles.screenOnly}>
        <ElectronicStatusBadge status={electronic.status} />
        {electronic.message && (
          <Alert variant={rejected ? 'error' : 'info'}>
            {electronic.message}
            {rejected && '. Esta factura no tiene validez fiscal hasta que la DGII la acepte.'}
          </Alert>
        )}
        {error && <Alert variant="error">{getErrorMessage(error)}</Alert>}
        {rejected && (
          <Actions>
            {canUpdateCustomer && <LinkButton to={`/customers/${invoice.customerId}/edit`}>Corregir cliente</LinkButton>}
            {canResend && <Button loading={isLoading} onClick={() => setConfirming(true)}>Reenviar a la DGII</Button>}
          </Actions>
        )}
      </div>
      {electronic.qrUrl && !rejected && (
        <div className={styles.seal}>
          <QRCodeSVG value={electronic.qrUrl} size={128} marginSize={2} title="Código QR de la factura electrónica" />
          <dl>
            <div><dt>Código de seguridad</dt><dd>{electronic.securityCode}</dd></div>
            <div><dt>Fecha de firma</dt><dd>{electronic.signedAt && formatDateTime(electronic.signedAt)}</dd></div>
          </dl>
        </div>
      )}
      <ConfirmDialog open={confirming} title="Reenviar a la DGII" confirmLabel="Reenviar"
        description="Se enviará con un e-NCF nuevo y los datos actuales del cliente. Corrige antes lo que indicó la DGII."
        onCancel={() => setConfirming(false)} onConfirm={() => { setConfirming(false); void resend(key) }} />
    </section>
  )
}
