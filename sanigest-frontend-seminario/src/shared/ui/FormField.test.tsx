// @vitest-environment jsdom
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'
import { SelectField } from './SelectField'

describe('FormField', () => {
  it('clicking the label focuses the select without forwarding the click (does not open the dropdown)', async () => {
    const onClick = vi.fn()
    render(<SelectField label="Estado" options={[{ value: 'A', label: 'Activo' }]} onClick={onClick} />)
    await userEvent.click(screen.getByText('Estado'))
    expect(document.activeElement).toBe(screen.getByLabelText('Estado'))
    expect(onClick).not.toHaveBeenCalled()
  })
})
