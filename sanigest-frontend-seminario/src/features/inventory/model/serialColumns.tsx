import { translator } from '@/shared/i18n'
import { formatBusinessDate, todayIso } from '@/shared/lib/businessDate'
import { Badge, type Column } from '@/shared/ui'
import { DocumentLink } from '@/features/products/StockHistory'
import type { StockSerial } from '../api/inventoryApi'
import { SERIAL_STATUS_LABELS, SERIAL_STATUS_TONES } from './serials'

const t = translator('inventory')
const doc = translator('documents')

export const serialColumn: Column<StockSerial> = { key: 'serial', header: t('serial'), render: (s) => s.serial }

export const serialStatusColumn: Column<StockSerial> =
  { key: 'status', header: doc('status'), render: (s) => <Badge tone={SERIAL_STATUS_TONES[s.status]}>{SERIAL_STATUS_LABELS[s.status]}</Badge> }

export const purchaseColumn: Column<StockSerial> = {
  key: 'purchase', header: t('purchase'),
  render: (s) => <DocumentLink movement={{ kind: 'PURCHASE', documentId: s.purchaseId, documentNumber: s.purchaseNumber }} />,
}
export const saleColumn: Column<StockSerial> =
  { key: 'sale', header: t('sale'), render: (s) => <DocumentLink movement={{ kind: 'SALE', documentId: s.saleId, documentNumber: s.saleNumber }} /> }

/** On its last day it still covers. */
export const warrantyColumn: Column<StockSerial> = {
  key: 'warranty', header: t('warranty'),
  render: ({ warrantyUntil: until }) => (until === null ? '—' : (
    <>{t('warrantyUntil', { date: formatBusinessDate(until) })} <Badge tone={until < todayIso() ? 'neutral' : 'success'}>{t(until < todayIso() ? 'warrantyOver' : 'warrantyValid')}</Badge></>
  )),
}
