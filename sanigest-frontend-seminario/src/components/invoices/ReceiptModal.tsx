import { useRef, useState } from 'react'
import { translator } from '@/shared/i18n'
import { PAPER_WIDTHS, printReceipt, type PaperWidth } from '@/shared/lib/printReceipt'
import { Actions, Alert, Button, Modal, SelectField } from '@/components/ui'
import { useGetInvoiceQuery } from '@/apis/invoices/invoicesApi'
import { isWaiting, POLL_MS, type InvoiceDetail } from '@/types/invoices'
import { PrintedReceipt, type CashGiven } from './PrintedReceipt'
import styles from './Receipt.module.css'
import { RECEIPT_TITLE, WAITING_SEAL, REJECTED_RECEIPT } from '@/constants/invoices'

const t = translator('invoices')
const WIDTH_KEY = 'sanigest.receipt-width'

function readWidth(): PaperWidth {
  try {
    return PAPER_WIDTHS.find((width) => String(width) === localStorage.getItem(WIDTH_KEY)) ?? PAPER_WIDTHS[0]
  } catch {
    return PAPER_WIDTHS[0]
  }
}

/** The receipt on screen, with the paper's width (it is remembered in this browser) and the print button. */
export function ReceiptPrinter({ invoice: initial, cash }: { invoice: InvoiceDetail; cash?: CashGiven }) {
  const [width, setWidth] = useState(readWidth)
  const paper = useRef<HTMLElement>(null)
  const { data } = useGetInvoiceQuery({ companyId: initial.companyId, id: initial.id })
  const invoice = data ?? initial
  const { electronic } = invoice
  // The signature and the DGII's response arrive in the background.
  useGetInvoiceQuery({ companyId: initial.companyId, id: initial.id }, { pollingInterval: electronic && isWaiting(electronic) ? POLL_MS : 0 })
  const rejected = electronic?.status === 'REJECTED'
  return (
    <div className={styles.printer}>
      {rejected && <Alert variant="error">{REJECTED_RECEIPT}</Alert>}
      {electronic && !rejected && !electronic.qrUrl && <Alert>{WAITING_SEAL}</Alert>}
      <div className={styles.preview}><PrintedReceipt ref={paper} invoice={invoice} cash={cash} width={width} /></div>
      <SelectField label={t('paperWidth')} value={String(width)} options={PAPER_WIDTHS.map((width) => ({ value: String(width), label: `${width} mm` }))}
        onChange={(event) => {
          const next = PAPER_WIDTHS.find((width) => String(width) === event.target.value) ?? PAPER_WIDTHS[0]
          setWidth(next)
          try {
            localStorage.setItem(WIDTH_KEY, String(next))
          } catch {
            // Without storage, it is valid for this time.
          }
        }} />
      <Actions><Button variant="secondary" disabled={rejected} onClick={() => printReceipt(paper.current, width)}>{RECEIPT_TITLE}</Button></Actions>
    </div>
  )
}

export function ReceiptModal({ open, invoice, onClose }: { open: boolean; invoice: InvoiceDetail; onClose: () => void }) {
  return <Modal open={open} title={t('receipt')} onClose={onClose}><ReceiptPrinter invoice={invoice} /></Modal>
}
