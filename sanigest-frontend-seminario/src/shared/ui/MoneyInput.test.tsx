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
  it('muestra el prefijo RD$ y el monto formateado fuera del campo', () => {
    render(<Harness initial="1234.5" />)
    expect(screen.getByText('RD$')).toBeTruthy()
    expect(input().value).toBe('1,234.50')
  })

  it('al escribir entrega el string normalizado y al salir formatea', async () => {
    render(<Harness />)
    await userEvent.click(input())
    expect(input().value).toBe('')
    await userEvent.type(input(), '1234.5')
    expect(input().value).toBe('1234.5')
    expect(value()).toBe('1234.50')
    await userEvent.tab()
    expect(input().value).toBe('1,234.50')
  })

  it('acepta un monto pegado con separador de miles', async () => {
    render(<Harness />)
    await userEvent.click(input())
    await userEvent.paste('1,234.5')
    expect(value()).toBe('1234.50')
    await userEvent.tab()
    expect(input().value).toBe('1,234.50')
  })

  it('no deja escribir más de 2 decimales ni el signo negativo', async () => {
    render(<Harness />)
    await userEvent.type(input(), '-12.345')
    expect(input().value).toBe('12.34')
    expect(value()).toBe('12.34')
  })

  it('vacío vale "0.00"', async () => {
    render(<Harness initial="50.00" />)
    await userEvent.clear(input())
    expect(value()).toBe('0.00')
    await userEvent.tab()
    expect(input().value).toBe('0.00')
  })

  it('con showPrefix={false} se ve como un input simple y el cero como "0"', async () => {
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
