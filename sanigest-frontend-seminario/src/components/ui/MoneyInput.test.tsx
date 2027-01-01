// @vitest-environment jsdom
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { useState } from 'react'
import { describe, expect, it } from 'vitest'
import { MoneyInput } from './MoneyInput'

function MoneyInputHarness({ initial = '0.00', showPrefix }: { initial?: string; showPrefix?: boolean }) {
  const [value, setValue] = useState(initial)
  return (
    <>
      <MoneyInput label="Caja general" value={value} onChange={setValue} showPrefix={showPrefix} />
      <output data-testid="value">{value}</output>
      <button type="button">otro</button>
    </>
  )
}

const getInput = () => screen.getByLabelText('Caja general') as HTMLInputElement
const displayedValue = () => screen.getByTestId('value').textContent

describe('MoneyInput', () => {
  it('shows the RD$ prefix and the formatted amount outside the field', () => {
    render(<MoneyInputHarness initial="1234.5" />)
    expect(screen.getByText('RD$')).toBeTruthy()
    expect(getInput().value).toBe('1,234.50')
  })

  it('on typing it delivers the normalized string and on leaving it formats', async () => {
    render(<MoneyInputHarness />)
    await userEvent.click(getInput())
    expect(getInput().value).toBe('')
    await userEvent.type(getInput(), '1234.5')
    expect(getInput().value).toBe('1234.5')
    expect(displayedValue()).toBe('1234.50')
    await userEvent.tab()
    expect(getInput().value).toBe('1,234.50')
  })

  it('accepts a pasted amount with a thousands separator', async () => {
    render(<MoneyInputHarness />)
    await userEvent.click(getInput())
    await userEvent.paste('1,234.5')
    expect(displayedValue()).toBe('1234.50')
    await userEvent.tab()
    expect(getInput().value).toBe('1,234.50')
  })

  it('does not allow typing more than 2 decimals or the negative sign', async () => {
    render(<MoneyInputHarness />)
    await userEvent.type(getInput(), '-12.345')
    expect(getInput().value).toBe('12.34')
    expect(displayedValue()).toBe('12.34')
  })

  it('empty is "0.00"', async () => {
    render(<MoneyInputHarness initial="50.00" />)
    await userEvent.clear(getInput())
    expect(displayedValue()).toBe('0.00')
    await userEvent.tab()
    expect(getInput().value).toBe('0.00')
  })

  it('with showPrefix={false} it looks like a simple input and zero like "0"', async () => {
    render(<MoneyInputHarness showPrefix={false} />)
    expect(screen.queryByText('RD$')).toBeNull()
    expect(getInput().value).toBe('0')
    await userEvent.type(getInput(), '1,234.567')
    expect(displayedValue()).toBe('1234.56')
    await userEvent.tab()
    expect(getInput().value).toBe('1,234.56')
    await userEvent.clear(getInput())
    await userEvent.tab()
    expect(displayedValue()).toBe('0.00')
    expect(getInput().value).toBe('0')
  })
})
