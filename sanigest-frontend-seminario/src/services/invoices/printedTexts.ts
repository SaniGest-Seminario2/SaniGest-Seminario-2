import type { InvoiceDetail } from '@/types/invoices'
import type { ReceiptType } from '@/types/documents'

/** Texts that only come out on paper. They are not translated: they are those of the tax documents. */

/** The DGII requires the type of receipt in words. */
const DOCUMENT_TITLES: Readonly<Record<ReceiptType, string>> = {
  CREDITO_FISCAL: 'Factura de Crédito Fiscal', CONSUMIDOR_FINAL: 'Factura de Consumo',
  REGIMEN_ESPECIAL: 'Factura para Regímenes Especiales', GUBERNAMENTAL: 'Factura Gubernamental',
}
export const documentTitle = (index: Pick<InvoiceDetail, 'receiptType' | 'electronic'>) =>
  `${DOCUMENT_TITLES[index.receiptType]}${index.electronic ? ' Electrónica' : ''}`
export const CREDIT_NOTE_DOCUMENT = 'Nota de Crédito'
export const ELECTRONIC_CREDIT_NOTE_DOCUMENT = 'Nota de Crédito Electrónica'
export const ISSUER = 'Emisor'
