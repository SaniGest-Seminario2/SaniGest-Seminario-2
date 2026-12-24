// @vitest-environment jsdom
import { fireEvent, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { useState } from 'react'
import { describe, expect, it, vi } from 'vitest'
import { ConfirmDialog } from './ConfirmDialog'
import { Modal } from './Modal'

function ModalHarness({ busy = false }: { busy?: boolean }) {
  const [open, setOpen] = useState(false)
  return (
    <>
      <button onClick={() => setOpen(true)}>Abrir</button>
      <Modal open={open} title="Detalle" onClose={() => setOpen(false)} busy={busy}>
        <p>Contenido</p>
      </Modal>
    </>
  )
}

describe('Modal', () => {
  it('se etiqueta con el título, mueve el foco dentro y lo devuelve al cerrar con Escape', async () => {
    const user = userEvent.setup()
    render(<ModalHarness />)
    const trigger = screen.getByRole('button', { name: 'Abrir' })
    await user.click(trigger)
    const dialog = screen.getByRole('dialog', { name: 'Detalle' })
    expect(dialog.contains(document.activeElement)).toBe(true)
    fireEvent.keyDown(dialog, { key: 'Escape' })
    expect(screen.queryByText('Contenido')).toBeNull()
    expect(document.activeElement).toBe(trigger)
  })

  it('no se cierra mientras está ocupado', async () => {
    const user = userEvent.setup()
    render(<ModalHarness busy />)
    await user.click(screen.getByRole('button', { name: 'Abrir' }))
    fireEvent.keyDown(screen.getByRole('dialog'), { key: 'Escape' })
    expect(screen.getByText('Contenido')).toBeTruthy()
  })
})

describe('ConfirmDialog', () => {
  const base = { open: true, title: 'Dar de baja', description: 'Texto', confirmLabel: 'Confirmar', onCancel: () => {} }

  it('exige escribir confirmText antes de habilitar la confirmación', async () => {
    const user = userEvent.setup()
    const onConfirm = vi.fn()
    render(<ConfirmDialog {...base} confirmText="Ferretería Sol" onConfirm={onConfirm} />)
    const confirm = screen.getByRole('button', { name: 'Confirmar' }) as HTMLButtonElement
    expect(confirm.disabled).toBe(true)
    await user.type(screen.getByLabelText(/^Escribe «Ferretería Sol» para confirmar/), 'Ferretería')
    expect(confirm.disabled).toBe(true)
    await user.type(screen.getByLabelText(/^Escribe «Ferretería Sol» para confirmar/), ' Sol')
    expect(confirm.disabled).toBe(false)
    await user.click(confirm)
    expect(onConfirm).toHaveBeenCalledTimes(1)
  })

  it('muestra el error y no se cierra con Escape mientras carga', () => {
    const onCancel = vi.fn()
    render(<ConfirmDialog {...base} loading error="Algo falló" onConfirm={() => {}} onCancel={onCancel} />)
    expect(screen.getByText('Algo falló')).toBeTruthy()
    fireEvent.keyDown(screen.getByRole('dialog'), { key: 'Escape' })
    expect(onCancel).not.toHaveBeenCalled()
  })
})
