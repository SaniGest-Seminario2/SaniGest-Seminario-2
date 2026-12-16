// @vitest-environment jsdom
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'
import { SelectField } from './SelectField'

describe('FormField', () => {
  it('el clic en la etiqueta enfoca el select sin reenviarle el clic (no abre el desplegable)', async () => {
    const onClick = vi.fn()
    render(<SelectField label="Estado" options={[{ value: 'A', label: 'Activo' }]} onClick={onClick} />)
    await userEvent.click(screen.getByText('Estado'))
    expect(document.activeElement).toBe(screen.getByLabelText('Estado'))
    expect(onClick).not.toHaveBeenCalled()
  })
})
