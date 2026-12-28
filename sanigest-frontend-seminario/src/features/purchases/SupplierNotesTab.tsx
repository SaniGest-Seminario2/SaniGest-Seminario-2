import { useState } from 'react'
import { usedTaxes } from '@/features/shared-ledger/model/addedTaxes'
import { getErrorMessage } from '@/shared/api'
import { toCents } from '@/shared/lib/decimal'
import { formatMoney } from '@/shared/lib/money'
import { formatQuantity } from '@/shared/lib/quantity'
import { Alert, Button, DataTable, Spinner, type Column } from '@/shared/ui'
import { useGetSupplierNotesQuery } from './api/purchasesApi'
import { formatBusinessDate } from './model/mappers'
import { usePurchasesAccess } from './model/purchasesAccess'
import { NOTE_KIND_LABELS, type SupplierNote } from './model/supplierNotes'
import type { PurchaseDetail } from './model/types'
import { NOTE_TITLE, SupplierNoteModal } from './SupplierNoteModal'
import styles from './SupplierNotes.module.css'

export const DRAFT_NOTES = 'Un borrador no admite notas. Corrige el borrador antes de registrarlo.'
export const NOTES_WITHOUT_NCF = 'Esta operación no tiene NCF: no hay un comprobante que una nota pueda modificar.'
export const NO_NOTES = 'El proveedor no ha enviado notas de crédito ni de débito.'

const COLUMNS: readonly Column<SupplierNote>[] = [
  { key: 'number', header: 'Número', render: (n) => n.number },
  { key: 'kind', header: 'Tipo', render: (n) => NOTE_KIND_LABELS[n.kind] },
  { key: 'ncf', header: 'NCF', render: (n) => n.ncf },
  { key: 'date', header: 'Fecha', render: (n) => formatBusinessDate(n.noteDate) },
  { key: 'reason', header: 'Motivo', render: (n) => n.reason },
  { key: 'returned', header: 'Devuelto', render: (n) => n.returned.map((l) => `${formatQuantity(l.quantity)} × ${l.productName}`).join(', ') || '—' },
  { key: 'taxes', header: 'Otros impuestos', render: (n) => usedTaxes(n.taxes).map((t) => `${t.short} ${formatMoney(n.taxes[t.name])}`).join(', ') || '—' },
  { key: 'total', header: 'Total', align: 'end', render: (n) => formatMoney(n.total) },
  { key: 'settled', header: 'Dinero movido', render: (n) => (toCents(n.settled) === 0n ? '—' : `${formatMoney(n.settled)} ${n.kind === 'CREDIT' ? 'recibidos' : 'pagados'}`) },
]

/** Notas de crédito y débito del proveedor sobre una operación registrada. */
export function PurchaseNotes({ purchase }: { purchase: PurchaseDetail }) {
  if (purchase.status === 'DRAFT') return <p>{DRAFT_NOTES}</p>
  if (purchase.ncf === null) return <p>{NOTES_WITHOUT_NCF}</p>
  return <RegisteredNotes purchase={purchase} />
}

function RegisteredNotes({ purchase: p }: { purchase: PurchaseDetail }) {
  const { updatableTypes } = usePurchasesAccess()
  const { data, error, isFetching, refetch } = useGetSupplierNotesQuery(
    { companyId: p.companyId, purchaseId: p.id }, { refetchOnMountOrArgChange: true })
  const [open, setOpen] = useState(false)
  const [registered, setRegistered] = useState<string | null>(null)
  if (!data) {
    if (isFetching || !error) return <Spinner label="Cargando notas" />
    return (
      <Alert variant="error">
        <p>{getErrorMessage(error)}</p>
        <Button variant="link" onClick={() => void refetch()}>Reintentar</Button>
      </Alert>
    )
  }
  return (
    <div className={styles.section}>
      {registered && <Alert variant="success">Nota {registered} registrada.</Alert>}
      <DataTable caption="Notas del proveedor" columns={COLUMNS} rows={data.notes} rowKey={(n) => n.id} emptyState={<p>{NO_NOTES}</p>} />
      {updatableTypes.includes(p.type) && (
        <div><Button onClick={() => { setRegistered(null); setOpen(true) }}>{NOTE_TITLE}</Button></div>
      )}
      <SupplierNoteModal open={open} purchase={p} data={data} onClose={() => setOpen(false)} onRegistered={setRegistered} />
    </div>
  )
}
