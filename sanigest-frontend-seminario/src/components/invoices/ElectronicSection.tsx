import { QRCodeSVG } from 'qrcode.react'
import { useState, type ReactNode } from 'react'
import { useCustomersAccess } from '@/hooks/access/customersAccess'
import { getErrorMessage } from '@/errors/apiError'
import { translator } from '@/shared/i18n'
import { usePrintTranslator } from '@/hooks/common/usePrintTranslator'
import { formatDateTime } from '@/shared/lib/formatDate'
import { Actions, Alert, Button, ConfirmDialog, LinkButton } from '@/components/ui'
import { useGetInvoiceQuery, useResendElectronicInvoiceMutation } from '@/apis/invoices/invoicesApi'
import { ElectronicStatusBadge } from './ElectronicStatusBadge'
import { electronicMessage } from '@/services/invoices/electronicMessage'
import { isWaiting, POLL_MS, type ElectronicInvoice, type InvoiceDetail } from '@/types/invoices'
import styles from './InvoiceDetailPage.module.css'

const t = translator('invoices')


/** Invoice: its status with the DGII and the resend of a rejected one. */
export function ElectronicSection({ invoice, electronic, canResend }: {
  invoice: InvoiceDetail; electronic: ElectronicInvoice; canResend: boolean
}) {
  const key = { companyId: invoice.companyId, id: invoice.id }
  // The response arrives in the background: the record is queried until it is there.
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
  /** Without it resending is not offered. */
  onResend?: () => void
  /** How to correct what the DGII rejected. */
  fix?: ReactNode
}

/** Status with the DGII, resend and stamp (QR and code) of a printed electronic document. */
export function ElectronicPanel({ electronic, document, error, loading, resendHint, onResend, fix }: PanelProps) {
  const doc = usePrintTranslator('documents', { taxDocument: true })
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
            {electronicMessage(electronic.message)}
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
