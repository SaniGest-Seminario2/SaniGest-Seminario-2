// @vitest-environment jsdom
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'
import { DataTable, type Column } from './DataTable'
import { Pagination } from './Pagination'

type Row = { id: string; name: string }
const columns: Column<Row>[] = [{ key: 'name', header: 'Nombre', render: (r) => r.name }]

describe('DataTable', () => {
  it('muestra el estado vacío', () => {
    render(<DataTable caption="Filas" columns={columns} rows={[]} rowKey={(r) => r.id} emptyState={<p>Nada aquí</p>} />)
    expect(screen.getByText('Nada aquí')).toBeTruthy()
  })

  it('muestra las filas', () => {
    render(<DataTable caption="Filas" columns={columns} rows={[{ id: '1', name: 'Ana' }]} rowKey={(r) => r.id} />)
    expect(screen.getByRole('cell', { name: 'Ana' })).toBeTruthy()
  })

  it('muestra el error con Reintentar', async () => {
    const onRetry = vi.fn()
    render(<DataTable caption="Filas" columns={columns} rows={undefined} rowKey={(r) => r.id}
      error={{ status: 500, message: 'Falló la carga', detail: null, fieldErrors: {} }} onRetry={onRetry} />)
    await userEvent.click(screen.getByRole('button', { name: 'Reintentar' }))
    expect(onRetry).toHaveBeenCalledTimes(1)
  })
})

describe('Pagination', () => {
  const page = (current: number) => ({ page: current, size: 20, totalElements: 45, totalPages: 3 })

  it('deshabilita Anterior en la primera página', () => {
    render(<Pagination page={page(0)} onPageChange={() => {}} />)
    expect(screen.getByText('Mostrando 1–20 de 45 registros')).toBeTruthy()
    expect((screen.getByRole('button', { name: 'Anterior' }) as HTMLButtonElement).disabled).toBe(true)
    expect((screen.getByRole('button', { name: 'Siguiente' }) as HTMLButtonElement).disabled).toBe(false)
  })

  it('deshabilita Siguiente en la última página', async () => {
    const onPageChange = vi.fn()
    render(<Pagination page={page(2)} onPageChange={onPageChange} />)
    expect(screen.getByText('Mostrando 41–45 de 45 registros')).toBeTruthy()
    expect((screen.getByRole('button', { name: 'Siguiente' }) as HTMLButtonElement).disabled).toBe(true)
    await userEvent.click(screen.getByRole('button', { name: 'Anterior' }))
    expect(onPageChange).toHaveBeenCalledWith(1)
  })

  it('sin resultados', () => {
    render(<Pagination page={{ page: 0, size: 20, totalElements: 0, totalPages: 0 }} onPageChange={() => {}} />)
    expect(screen.getByText('Sin resultados')).toBeTruthy()
  })

  it('sin botones con una sola página', () => {
    render(<Pagination page={{ page: 0, size: 20, totalElements: 5, totalPages: 1 }} onPageChange={() => {}} />)
    expect(screen.getByText('Mostrando 1–5 de 5 registros')).toBeTruthy()
    expect(screen.queryByRole('button', { name: 'Anterior' })).toBeNull()
    expect(screen.queryByRole('button', { name: 'Siguiente' })).toBeNull()
  })
})
