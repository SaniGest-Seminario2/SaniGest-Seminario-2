import { useState, type ReactNode } from 'react'
import { Actions } from './Actions'
import { Alert } from './Alert'
import { Button } from './Button'
import { Modal } from './Modal'
import { TextField } from './TextField'
import { translator } from '@/shared/i18n'

const t = translator('common')

type ConfirmDialogProps = {
  open: boolean
  title: string
  description: ReactNode
  confirmLabel: string
  cancelLabel?: string
  danger?: boolean
  loading?: boolean
  /** Mensaje de error de la última confirmación; se muestra dentro del diálogo. */
  error?: string | null
  /**
   * Texto que el usuario debe escribir para habilitar la confirmación (acciones críticas e irreversibles). Exige
   * leer lo que se confirma en lugar de pulsar por reflejo.
   */
  confirmText?: string
  onConfirm: () => void
  onCancel: () => void
}

export function ConfirmDialog(props: ConfirmDialogProps) {
  // El contenido se monta al abrir: así lo escrito en `confirmText` se reinicia en cada apertura.
  return (
    <Modal open={props.open} title={props.title} onClose={props.onCancel} busy={props.loading}>
      {props.open && <ConfirmBody {...props} />}
    </Modal>
  )
}

function ConfirmBody({ description, confirmLabel, cancelLabel = t('cancel'), danger = false, loading = false, error,
  confirmText, onConfirm, onCancel }: ConfirmDialogProps) {
  const [typed, setTyped] = useState('')
  const matches = confirmText === undefined || typed.trim() === confirmText.trim()
  return (
    <form onSubmit={(event) => { event.preventDefault(); if (matches && !loading) onConfirm() }} noValidate>
      {error && <Alert variant="error">{error}</Alert>}
      <div>{description}</div>
      {confirmText !== undefined && (
        <div style={{ margin: '16px 0' }}>
          <TextField label={t('typeToConfirm', { text: confirmText })} required placeholder={t('typeToConfirmPlaceholder')} value={typed} autoComplete="off"
            spellCheck={false} onChange={(event) => setTyped(event.target.value)} disabled={loading} />
        </div>
      )}
      <Actions>
        <Button variant="secondary" onClick={onCancel} disabled={loading}>{cancelLabel}</Button>
        <Button type="submit" variant={danger ? 'danger' : 'primary'} loading={loading} disabled={!matches}>
          {confirmLabel}
        </Button>
      </Actions>
    </form>
  )
}
