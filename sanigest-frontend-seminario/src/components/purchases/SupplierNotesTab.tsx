import { useState } from 'react'
import { usedTaxes } from '@/services/shared-ledger/addedTaxes'
import { getErrorMessage } from '@/errors/apiError'
import { translator } from '@/shared/i18n'
import { toCents } from '@/shared/lib/decimal'
import { formatMoney } from '@/shared/lib/money'
import { formatQuantity } from '@/shared/lib/quantity'
import { Alert, Button, DataTable, Spinner, type Column } from '@/components/ui'
import { useGetSupplierNotesQuery } from '@/apis/purchases/purchasesApi'
import { formatBusinessDate } from '@/services/purchases/purchaseMappers'
import { usePurchasesAccess } from '@/hooks/access/purchasesAccess'
import { NOTE_KIND_LABELS, type SupplierNote } from '@/services/purchases/supplierNotes'
import type { PurchaseDetail } from '@/types/purchases'
import { DRAFT_NOTES, NOTES_WITHOUT_NCF, NO_NOTES, NOTE_TITLE } from '@/constants/purchases'
import { SupplierNoteModal } from './SupplierNoteModal'
import styles from './SupplierNotes.module.css'

const t = translator('purchases')
const common = translator('common')
const doc = translator('documents')

const COLUMNS: readonly Column<SupplierNote>[] = [
  { key: 'number', header: doc('number'), render: (note) => note.number },
  { key: 'kind', header: common('type'), render: (note) => NOTE_KIND_LABELS[note.kind] },
  { key: 'ncf', header: 'NCF', render: (note) => note.ncf },
  { key: 'date', header: doc('date'), render: (note) => formatBusinessDate(note.noteDate) },
  { key: 'reason', header: doc('reason'), render: (note) => note.reason },
  { key: 'returned', header: t('returned'), render: (note) => note.returned.map((line) => `${formatQuantity(line.quantity)} × ${line.productName}${line.serials.length > 0 ? ` (${line.serials.join(', ')})` : ''}`).join(', ') || '—' },
  { key: 'taxes', header: t('otherTaxes'), render: (note) => usedTaxes(note.taxes).map(({ name, short }) => `${short} ${formatMoney(note.taxes[name])}`).join(', ') || '—' },
  { key: 'total', header: doc('total'), align: 'end', render: (note) => formatMoney(note.total) },
  { key: 'settled', header: t('moneyMoved'), render: (note) => (toCents(note.settled) === 0n ? '—' : t(note.kind === 'CREDIT' ? 'moneyReceived' : 'moneyPaid', { amount: formatMoney(note.settled) })) },
]

/** The supplier's credit and debit notes on a registered operation. */
export function PurchaseNotes({ purchase }: { purchase: PurchaseDetail }) {
  if (purchase.status === 'DRAFT') return <p>{DRAFT_NOTES}</p>
  if (purchase.ncf === null) return <p>{NOTES_WITHOUT_NCF}</p>
  return <RegisteredNotes purchase={purchase} />
}

function RegisteredNotes({ purchase }: { purchase: PurchaseDetail }) {
  const { updatableTypes } = usePurchasesAccess()
  const { data, error, isFetching, refetch } = useGetSupplierNotesQuery(
    { companyId: purchase.companyId, purchaseId: purchase.id }, { refetchOnMountOrArgChange: true })
  const [open, setOpen] = useState(false)
  const [registered, setRegistered] = useState<string | null>(null)
  if (!data) {
    if (isFetching || !error) return <Spinner label={t('loadingNotes')} />
    return (
      <Alert variant="error">
        <p>{getErrorMessage(error)}</p>
        <Button variant="link" onClick={() => void refetch()}>{common('retry')}</Button>
      </Alert>
    )
  }
  return (
    <div className={styles.section}>
      {registered && <Alert variant="success">{t('noteRecorded', { number: registered })}</Alert>}
      <DataTable caption={t('supplierNotes')} columns={COLUMNS} rows={data.notes} rowKey={(note) => note.id} emptyState={<p>{NO_NOTES}</p>} />
      {updatableTypes.includes(purchase.type) && (
        <div><Button onClick={() => { setRegistered(null); setOpen(true) }}>{NOTE_TITLE}</Button></div>
      )}
      <SupplierNoteModal open={open} purchase={purchase} data={data} onClose={() => setOpen(false)} onRegistered={setRegistered} />
    </div>
  )
}
