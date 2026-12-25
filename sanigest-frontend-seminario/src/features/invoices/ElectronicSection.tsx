import { QRCodeSVG } from 'qrcode.react'
import { useState, type ReactNode } from 'react'
import { useCustomersAccess } from '@/features/customers/model/customersAccess'
import { getErrorMessage } from '@/shared/api'
import { formatDateTime } from '@/shared/lib/formatDate'
import { Actions, Alert, Button, ConfirmDialog, LinkButton } from '@/shared/ui'
import { useGetInvoiceQuery, useResendElectronicInvoiceMutation } from './api/invoicesApi'
import { ElectronicStatusBadge } from './ElectronicStatusBadge'
import { isWaiting, POLL_MS, type ElectronicInvoice, type InvoiceDetail } from './model/types'
import styles from './InvoiceDetailPage.module.css'

export const NO_FISCAL_VALUE = 'Factura de prueba, sin validez fiscal'

/** Factura: su estado ante la DGII y el reenvío de una rechazada. */
export function ElectronicSection({ invoice, electronic, canResend }: {
  invoice: InvoiceDetail; electronic: ElectronicInvoice; canResend: boolean
}) {
  const key = { companyId: invoice.companyId, id: invoice.id }
  // La respuesta llega en segundo plano: se consulta la ficha hasta tenerla.
  useGetInvoiceQuery(key, { pollingInterval: isWaiting(electronic) ? POLL_MS : 0 })
  const [resend, { isLoading, error }] = useResendElectronicInvoiceMutation()
  const { canUpdate: canUpdateCustomer } = useCustomersAccess()
  return (
    <ElectronicPanel electronic={electronic} document="factura" noFiscalValue={NO_FISCAL_VALUE} error={error} loading={isLoading}
      resendHint="Se enviará con un e-NCF nuevo y los datos actuales del cliente. Corrige antes lo que indicó la DGII."
      onResend={canResend ? () => void resend(key) : undefined}
      fix={canUpdateCustomer && <LinkButton to={`/customers/${invoice.customerId}/edit`}>Corregir cliente</LinkButton>} />
  )
}

type PanelProps = {
  electronic: ElectronicInvoice
  document: 'factura' | 'nota de crédito'
  noFiscalValue: string
  error: unknown
  loading: boolean
  resendHint: string
  /** Sin él no se ofrece reenviar. */
  onResend?: () => void
  /** Cómo corregir lo que rechazó la DGII. */
  fix?: ReactNode
}

/** Estado ante la DGII, reenvío y sello (QR y código) de un documento electrónico impreso. */
export function ElectronicPanel({ electronic, document, noFiscalValue, error, loading, resendHint, onResend, fix }: PanelProps) {
  const [confirming, setConfirming] = useState(false)
  const rejected = electronic.status === 'REJECTED'
  return (
    <section className={styles.electronic} aria-label="Factura electrónica">
      {electronic.simulated && <p className={styles.simulated}>{noFiscalValue}</p>}
      <div className={styles.screenOnly}>
        <ElectronicStatusBadge status={electronic.status} />
        {electronic.message && (
          <Alert variant={rejected ? 'error' : 'info'}>
            {electronic.message}
            {rejected && `. Esta ${document} no tiene validez fiscal hasta que la DGII la acepte.`}
          </Alert>
        )}
        {error !== undefined && <Alert variant="error">{getErrorMessage(error)}</Alert>}
        {rejected && (
          <Actions>
            {fix}
            {onResend && <Button loading={loading} onClick={() => setConfirming(true)}>Reenviar a la DGII</Button>}
          </Actions>
        )}
      </div>
      {electronic.qrUrl && !rejected && (
        <div className={styles.seal}>
          <QRCodeSVG value={electronic.qrUrl} size={128} marginSize={2} title={`Código QR de la ${document} electrónica`} />
          <dl>
            <div><dt>Código de seguridad</dt><dd>{electronic.securityCode}</dd></div>
            <div><dt>Fecha de firma</dt><dd>{electronic.signedAt && formatDateTime(electronic.signedAt)}</dd></div>
          </dl>
        </div>
      )}
      <ConfirmDialog open={confirming} title="Reenviar a la DGII" confirmLabel="Reenviar" description={resendHint}
        onCancel={() => setConfirming(false)} onConfirm={() => { setConfirming(false); onResend?.() }} />
    </section>
  )
}
