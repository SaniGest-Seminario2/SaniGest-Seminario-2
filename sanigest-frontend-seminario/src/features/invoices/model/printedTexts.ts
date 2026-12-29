import type { InvoiceDetail, ReceiptType } from './types'

/** Textos que solo salen en el papel. No se traducen: son los del comprobante. */

/** La DGII exige el tipo de comprobante en palabras. */
const DOCUMENT_TITLES: Readonly<Record<ReceiptType, string>> = {
  CREDITO_FISCAL: 'Factura de Crédito Fiscal', CONSUMIDOR_FINAL: 'Factura de Consumo',
  REGIMEN_ESPECIAL: 'Factura para Regímenes Especiales', GUBERNAMENTAL: 'Factura Gubernamental',
}
export const documentTitle = (i: Pick<InvoiceDetail, 'receiptType' | 'electronic'>) =>
  `${DOCUMENT_TITLES[i.receiptType]}${i.electronic ? ' Electrónica' : ''}`
export const CREDIT_NOTE_DOCUMENT = 'Nota de Crédito'
export const ELECTRONIC_CREDIT_NOTE_DOCUMENT = 'Nota de Crédito Electrónica'
export const QUOTE_DOCUMENT = 'Cotización'
export const ISSUER = 'Emisor'
