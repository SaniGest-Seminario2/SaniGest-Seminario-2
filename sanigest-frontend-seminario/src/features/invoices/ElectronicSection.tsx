import { QRCodeSVG } from 'qrcode.react'
import { useState, type ReactNode } from 'react'
import { useCustomersAccess } from '@/features/customers/model/customersAccess'
import { getErrorMessage } from '@/shared/api'
import { translator } from '@/shared/i18n'
import { usePrintTranslator } from '@/shared/i18n/usePrintTranslator'
import { formatDateTime } from '@/shared/lib/formatDate'
import { Actions, Alert, Button, ConfirmDialog, LinkButton } from '@/shared/ui'
import { useGetInvoiceQuery, useResendElectronicInvoiceMutation } from './api/invoicesApi'
import { ElectronicStatusBadge } from './ElectronicStatusBadge'
import { isWaiting, POLL_MS, type ElectronicInvoice, type InvoiceDetail } from './model/types'
import styles from './InvoiceDetailPage.module.css'

const t = translator('invoices')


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
    <ElectronicPanel electronic={electronic} document="invoice" error={error} loading={isLoading}
      resendHint={t('resendInvoiceHint')}
      onResend={canResend ? () => void resend(key) : undefined}
      fix={canUpdateCustomer && <LinkButton to={`/customers/${invoice.customerId}/edit`}>{t('fixCustomer')}</LinkButton>} />
  )
}

type PanelProps = {
  electronic: ElectronicInvoice
  document: 'invoice' | 'creditNote'
  error: unknown
  loading: boolean
  resendHint: string
  /** Sin él no se ofrece reenviar. */
  onResend?: () => void
  /** Cómo corregir lo que rechazó la DGII. */
  fix?: ReactNode
}

/** Estado ante la DGII, reenvío y sello (QR y código) de un documento electrónico impreso. */
export function ElectronicPanel({ electronic, document, error, loading, resendHint, onResend, fix }: PanelProps) {
  const doc = usePrintTranslator('documents')
  const isInvoice = document === 'invoice'
  const [confirming, setConfirming] = useState(false)
  const rejected = electronic.status === 'REJECTED'
  return (
    <section className={styles.electronic} aria-label={doc('electronicInvoice')}>
      {electronic.simulated && <p className={styles.simulated}>{doc(isInvoice ? 'testInvoice' : 'testCreditNote')}</p>}
      <div className={styles.screenOnly}>
        <ElectronicStatusBadge status={electronic.status} />
        {electronic.message && (
          <Alert variant={rejected ? 'error' : 'info'}>
            {electronic.message}
            {rejected && `. ${t(isInvoice ? 'rejectedInvoice' : 'rejectedNote')}`}
          </Alert>
        )}
        {error !== undefined && <Alert variant="error">{getErrorMessage(error)}</Alert>}
        {rejected && (
          <Actions>
            {fix}
            {onResend && <Button loading={loading} onClick={() => setConfirming(true)}>{t('resendToDgii')}</Button>}
          </Actions>
        )}
      </div>
      {electronic.qrUrl && !rejected && (
        <div className={styles.seal}>
          <QRCodeSVG value={electronic.qrUrl} size={128} marginSize={2} title={doc(isInvoice ? 'invoiceQr' : 'creditNoteQr')} />
          <dl>
            <div><dt>{doc('securityCode')}</dt><dd>{electronic.securityCode}</dd></div>
            <div><dt>{doc('signedAt')}</dt><dd>{electronic.signedAt && formatDateTime(electronic.signedAt)}</dd></div>
          </dl>
        </div>
      )}
      <ConfirmDialog open={confirming} title={t('resendToDgii')} confirmLabel={t('resend')} description={resendHint}
        onCancel={() => setConfirming(false)} onConfirm={() => { setConfirming(false); onResend?.() }} />
    </section>
  )
}
