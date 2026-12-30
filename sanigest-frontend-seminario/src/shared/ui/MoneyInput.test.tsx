// @vitest-environment jsdom
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { useState } from 'react'
import { describe, expect, it } from 'vitest'
import { MoneyInput } from './MoneyInput'

function Harness({ initial = '0.00', showPrefix }: { initial?: string; showPrefix?: boolean }) {
  const [value, setValue] = useState(initial)
  return (
    <>
      <MoneyInput label="Caja general" value={value} onChange={setValue} showPrefix={showPrefix} />
      <output data-testid="value">{value}</output>
      <button type="button">otro</button>
    </>
  )
}

const input = () => screen.getByLabelText('Caja general') as HTMLInputElement
const value = () => screen.getByTestId('value').textContent

describe('MoneyInput', () => {
  it('shows the RD$ prefix and the formatted amount outside the field', () => {
    render(<Harness initial="1234.5" />)
    expect(screen.getByText('RD$')).toBeTruthy()
    expect(input().value).toBe('1,234.50')
  })

  it('on typing it delivers the normalized string and on leaving it formats', async () => {
    render(<Harness />)
    await userEvent.click(input())
    expect(input().value).toBe('')
    await userEvent.type(input(), '1234.5')
    expect(input().value).toBe('1234.5')
    expect(value()).toBe('1234.50')
    await userEvent.tab()
    expect(input().value).toBe('1,234.50')
  })

  it('accepts a pasted amount with a thousands separator', async () => {
    render(<Harness />)
    await userEvent.click(input())
    await userEvent.paste('1,234.5')
    expect(value()).toBe('1234.50')
    await userEvent.tab()
    expect(input().value).toBe('1,234.50')
  })

  it('does not allow typing more than 2 decimals or the negative sign', async () => {
    render(<Harness />)
    await userEvent.type(input(), '-12.345')
    expect(input().value).toBe('12.34')
    expect(value()).toBe('12.34')
  })

  it('empty is "0.00"', async () => {
    render(<Harness initial="50.00" />)
    await userEvent.clear(input())
    expect(value()).toBe('0.00')
    await userEvent.tab()
    expect(input().value).toBe('0.00')
  })

  it('with showPrefix={false} it looks like a simple input and zero like "0"', async () => {
    render(<Harness showPrefix={false} />)
    expect(screen.queryByText('RD$')).toBeNull()
    expect(input().value).toBe('0')
    await userEvent.type(input(), '1,234.567')
    expect(value()).toBe('1234.56')
    await userEvent.tab()
    expect(input().value).toBe('1,234.56')
    await userEvent.clear(input())
    await userEvent.tab()
    expect(value()).toBe('0.00')
    expect(input().value).toBe('0')
  })
})
