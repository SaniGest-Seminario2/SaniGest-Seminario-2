import { useState } from 'react'
import { useNavigate } from 'react-router'
import { getErrorMessage } from '@/shared/api'
import { Button, ConfirmDialog } from '@/shared/ui'

export const DELETE_OPENING = 'Eliminar saldo inicial'

/** Para corregir una importación. El servidor solo lo admite mientras no tenga cobros ni pagos. */
export function DeleteOpeningBalance({ number, party, conflict, listPath, onDelete }: {
  number: string
  party: string
  /** Mensaje del 409. */
  conflict: string
  listPath: string
  onDelete: () => Promise<unknown>
}) {
  const navigate = useNavigate()
  const [open, setOpen] = useState(false)
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState<string | null>(null)

  async function confirm() {
    setLoading(true)
    setError(null)
    try {
      await onDelete()
      void navigate(listPath, { replace: true })
    } catch (e) {
      setLoading(false)
      setError(getErrorMessage(e, { 409: conflict }))
    }
  }

  return (
    <>
      <Button variant="secondary" onClick={() => { setError(null); setOpen(true) }}>{DELETE_OPENING}</Button>
      <ConfirmDialog open={open} danger title="¿Eliminar el saldo inicial?" confirmLabel="Eliminar" loading={loading} error={error}
        description={<p>Se quitará el saldo {number} de {party}. Si fue un error, puedes importarlo de nuevo ya corregido.</p>}
        onConfirm={() => void confirm()} onCancel={() => setOpen(false)} />
    </>
  )
}
