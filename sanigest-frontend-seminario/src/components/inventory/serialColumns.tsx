import { translator } from '@/shared/i18n'
import { formatBusinessDate, todayIso } from '@/shared/lib/businessDate'
import { Badge, type Column } from '@/components/ui'
import { DocumentLink } from './StockHistory'
import type { StockSerial } from '@/types/inventory'
import { SERIAL_STATUS_LABELS, SERIAL_STATUS_TONES } from '@/services/inventory/serials'

const t = translator('inventory')
const doc = translator('documents')

export const serialColumn: Column<StockSerial> = { key: 'serial', header: t('serial'), render: (serial) => serial.serial }

export const serialStatusColumn: Column<StockSerial> =
  { key: 'status', header: doc('status'), render: (serial) => <Badge tone={SERIAL_STATUS_TONES[serial.status]}>{SERIAL_STATUS_LABELS[serial.status]}</Badge> }

export const purchaseColumn: Column<StockSerial> = {
  key: 'purchase', header: t('purchase'),
  render: (serial) => <DocumentLink movement={{ kind: 'PURCHASE', documentId: serial.purchaseId, documentNumber: serial.purchaseNumber }} />,
}
export const saleColumn: Column<StockSerial> =
  { key: 'sale', header: t('sale'), render: (serial) => <DocumentLink movement={{ kind: 'SALE', documentId: serial.saleId, documentNumber: serial.saleNumber }} /> }

/** On its last day it still covers. */
export const warrantyColumn: Column<StockSerial> = {
  key: 'warranty', header: t('warranty'),
  render: ({ warrantyUntil: until }) => (until === null ? '—' : (
    <>{t('warrantyUntil', { date: formatBusinessDate(until) })} <Badge tone={until < todayIso() ? 'neutral' : 'success'}>{t(until < todayIso() ? 'warrantyOver' : 'warrantyValid')}</Badge></>
  )),
}
