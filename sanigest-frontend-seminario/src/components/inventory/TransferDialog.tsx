import { useState, type ReactNode } from 'react'
import { useQuantityDecimals } from '@/hooks/company-settings/useQuantityDecimals'
import counting from './StockAdjustments.module.css'
import { getErrorMessage, isApiError, isUncertainWrite } from '@/errors/apiError'
import { StrongText } from '@/components/common/StrongText'
import { useIdempotencyKey } from '@/hooks/common/useIdempotencyKey'
import { useSingleSubmit } from '@/hooks/common/useSingleSubmit'
import { translator } from '@/shared/i18n'
import { compareQuantities, formatQuantity, normalizeQuantity } from '@/shared/lib/quantity'
import { Actions, Alert, Button, DataTable, Modal, TextAreaField, type Column } from '@/components/ui'
import { useActOnTransferMutation } from '@/apis/inventory/transfersApi'
import type { StockTransfer, StockTransferLine, TransferAction, TransferQuantity } from '@/types/inventory'
import styles from './Inventory.module.css'
import { SerialsField } from './SerialsField'
import { arrivedProblem, pendingOf, pendingSerials, TRANSFER_NOTES_MAX } from '@/services/inventory/transfers'

const t = translator('transfers')
const common = translator('common')
const products = translator('products')

/** Why the server did not send it: `lines` by product. */
export type TransferRejection = { message: string; lines: Readonly<Record<string, string>> }

type Props = {
  companyId: number
  transfer: StockTransfer
  action: TransferAction['action']
  fromName: string
  toName: string
  onClose: () => void
  onDone: () => void
  /** Rejected by what its products have: it is shown next to them, on the page. */
  onRejected: (rejection: TransferRejection) => void
}

/** Confirms an action on a transfer, with what it needs: what arrived, or why something is missing. */
export function TransferDialog(props: Props) {
  const { transfer, action, companyId, onClose } = props
  const [act] = useActOnTransferMutation()
  const idempotency = useIdempotencyKey()
  const [error, setError] = useState<string | null>(null)
  const [byProduct, setByProduct] = useState<TransferRejection['lines']>({})

  async function sendAction(request: TransferAction) {
    setError(null)
    setByProduct({})
    const { data, error: failure } = await act({ companyId, id: transfer.id, idempotencyKey: idempotency.keyFor(request), ...request })
    if (data) return props.onDone()
    idempotency.rejected()
    if (isUncertainWrite(failure)) return setError(t('uncertain'))
    const fields = isApiError(failure) ? failure.fieldErrors : {}
    const sent: readonly { productId: string }[] = request.action === 'receive' ? request.body.lines : transfer.lines
    const lines: Record<string, string> = {}
    const others: string[] = []
    for (const [field, message] of Object.entries(fields)) {
      const line = /^lines\.(\d+)\./.exec(field)
      if (line) lines[sent[Number(line[1])].productId] = message
      else others.push(message)
    }
    const message = Object.keys(lines).length > 0 ? t('rejectedLines') : others.join(' ') || getErrorMessage(failure, { 409: t('changed') })
    if (action === 'send' && Object.keys(lines).length > 0) return props.onRejected({ message, lines })
    setByProduct(lines)
    setError(message)
  }
  const [submit, saving] = useSingleSubmit(sendAction)
  const { version } = transfer
  const form = { error, saving, onClose }
  const title = t(`title_${action}`, { number: transfer.number })

  return (
    <Modal open title={title} onClose={onClose} busy={saving} wide={action === 'receive'}>
      {action === 'receive' ? (
        <ReceiveForm {...form} companyId={companyId} transfer={transfer} toName={props.toName} rejected={byProduct}
          onSubmit={(lines) => void submit({ action, body: { version, lines } })} />
      ) : action === 'close' ? (
        <CloseForm {...form} transfer={transfer} fromName={props.fromName} onSubmit={(reason) => void submit({ action, body: { version, reason } })} />
      ) : (
        <DialogForm {...form} label={t(action === 'send' ? 'send' : 'cancelTransfer')} danger={action === 'cancel'}
          onSubmit={() => void submit({ action, body: { version } })}>
          <p><StrongText>{t(action === 'send' ? 'sendText' : 'cancelText', { from: props.fromName, to: props.toName })}</StrongText></p>
        </DialogForm>
      )}
    </Modal>
  )
}

type FormProps = { error: string | null; saving: boolean; onClose: () => void }

function DialogForm({ error, saving, onClose, label, danger = false, onSubmit, children }: FormProps & {
  label: string; danger?: boolean; onSubmit: () => void; children: ReactNode
}) {
  return (
    <form noValidate className={styles.form} onSubmit={(event) => { event.preventDefault(); onSubmit() }}>
      {error && <Alert variant="error">{error}</Alert>}
      {children}
      <Actions>
        <Button variant="secondary" onClick={onClose} disabled={saving}>{t('back')}</Button>
        <Button type="submit" variant={danger ? 'danger' : 'primary'} loading={saving} loadingText={common('saving')}>{label}</Button>
      </Actions>
    </form>
  )
}

const missingLines = (transfer: StockTransfer) => transfer.lines.filter((line) => compareQuantities(pendingOf(line), '0') > 0)

/** It starts with everything that is missing: if all of it arrived, there is nothing to type. */
function ReceiveForm({ companyId, transfer, toName, rejected, onSubmit, ...form }: FormProps & {
  companyId: number; transfer: StockTransfer; toName: string; rejected: TransferRejection['lines']; onSubmit: (lines: TransferQuantity[]) => void
}) {
  const decimals = useQuantityDecimals(companyId)
  const lines = missingLines(transfer)
  const allPendingQuantities = () => Object.fromEntries(lines.map((line) => [line.productId, pendingOf(line)]))
  const [arrived, setArrived] = useState<Readonly<Record<string, string>>>(allPendingQuantities)
  const allSerials = () => Object.fromEntries(lines.map((line) => [line.productId, pendingSerials(line)]))
  const [serials, setSerials] = useState<Readonly<Record<string, readonly string[]>>>(allSerials)
  const [empty, setEmpty] = useState(false)
  const problemOf = (stockTransferLine: StockTransferLine) => arrivedProblem(arrived[stockTransferLine.productId], pendingOf(stockTransferLine), decimals)
  const setAll = (next: Readonly<Record<string, string>>) => { setEmpty(false); setArrived(next) }

  function submit() {
    if (lines.some((line) => problemOf(line) !== null)) return
    const body = lines.map((line) => ({ productId: line.productId, quantity: normalizeQuantity(arrived[line.productId]) ?? '0',
      ...(line.serials.length > 0 && { serials: [...serials[line.productId]] }) }))
      .filter((line) => compareQuantities(line.quantity, '0') > 0)
    if (body.length === 0) return setEmpty(true)
    onSubmit(body)
  }

  const columns: readonly Column<StockTransferLine>[] = [
    {
      key: 'name', header: products('product'),
      render: (line) => {
        const problem = problemOf(line) ?? rejected[line.productId]
        return (
          <>
            {line.sku} · {line.productName}
            {line.serials.length > 0 && (
              <SerialsField label={t('arrivedSerialsOf', { name: line.productName })} value={serials[line.productId]} options={pendingSerials(line)} quantity={pendingOf(line)}
                disabled={form.saving} onChange={(next) => {
                  setSerials((current) => ({ ...current, [line.productId]: next }))
                  setAll({ ...arrived, [line.productId]: String(next.length) })
                }} />
            )}
            {problem && <p className={counting.error}>{problem}</p>}
          </>
        )
      },
    },
    { key: 'pending', header: t('pending'), align: 'end', render: (line) => formatQuantity(pendingOf(line)) },
    {
      key: 'arrived', header: t('arrived'), align: 'end',
      render: (line) => (line.serials.length > 0 ? arrived[line.productId] || '0' : (
        <input className={counting.counted} inputMode="decimal" autoComplete="off" aria-label={t('arrivedOf', { name: line.productName })}
          disabled={form.saving} aria-invalid={problemOf(line) ? true : undefined} value={arrived[line.productId]}
          onChange={(event) => setAll({ ...arrived, [line.productId]: event.target.value })} />
      )),
    },
  ]
  return (
    <DialogForm {...form} label={t('recordReception')} onSubmit={submit}>
      <p><StrongText>{t('receiveText', { to: toName })}</StrongText></p>
      <div className={styles.fill}>
        <Button variant="link" disabled={form.saving} onClick={() => { setAll(allPendingQuantities()); setSerials(allSerials()) }}>{t('allArrived')}</Button>
        <Button variant="link" disabled={form.saving} onClick={() => { setAll(Object.fromEntries(lines.map((line) => [line.productId, '']))); setSerials(Object.fromEntries(lines.map((line) => [line.productId, []]))) }}>{t('clear')}</Button>
      </div>
      <DataTable bare caption={t('arrived')} columns={columns} rows={lines} rowKey={(line) => line.productId} />
      {empty && <Alert variant="error">{t('nothingArrived')}</Alert>}
    </DialogForm>
  )
}

function CloseForm({ transfer, fromName, onSubmit, ...form }: FormProps & {
  transfer: StockTransfer; fromName: string; onSubmit: (reason: string) => void
}) {
  const [reason, setReason] = useState('')
  const [checked, setChecked] = useState(false)
  return (
    <DialogForm {...form} label={t('close')} danger
      onSubmit={() => { setChecked(true); if (reason.trim()) onSubmit(reason.trim()) }}>
      <p><StrongText>{t('closeText', { from: fromName })}</StrongText></p>
      <ul>
        {missingLines(transfer).map((missingLine) => <li key={missingLine.productId}>{t('missingItem', { quantity: formatQuantity(pendingOf(missingLine)), name: missingLine.productName })}</li>)}
      </ul>
      <TextAreaField label={t('closeReason')} rows={3} required maxLength={TRANSFER_NOTES_MAX} placeholder={t('closeExample')} value={reason}
        error={checked && !reason.trim() ? t('explainMissing') : undefined} onChange={(event) => setReason(event.target.value)} />
    </DialogForm>
  )
}
