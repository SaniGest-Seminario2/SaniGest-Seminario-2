// @vitest-environment jsdom
import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'
import type { Page } from '@/types/api'
import type { Column } from '@/components/ui'
import { ListPanel } from './ListPanel'

type TestRow = { id: string; name: string }
const COLUMNS: Column<TestRow>[] = [{ key: 'name', header: 'Nombre', render: (row) => row.name }]
const createPage = (items: TestRow[], extra: Partial<Page<TestRow>> = {}): Page<TestRow> => ({
  items, page: 0, size: 20, totalElements: items.length, totalPages: items.length ? 1 : 0, ...extra,
})

function renderPanel(props: Partial<Parameters<typeof ListPanel<TestRow>>[0]> = {}) {
  const handlers = { search: vi.fn(), filter: vi.fn(), retry: vi.fn(), pageChange: vi.fn() }
  render(
    <ListPanel<TestRow>
      caption="Registros"
      search={{ value: '', onChange: handlers.search }}
      filter={{ value: '', onChange: handlers.filter, options: [{ value: '', label: 'Todos' }, { value: 'X', label: 'Equis' }] }}
      columns={COLUMNS}
      rowKey={(row) => row.id}
      data={createPage([{ id: '1', name: 'Uno' }])}
      loading={false}
      errorMessage={null}
      onRetry={handlers.retry}
      onPageChange={handlers.pageChange}
      emptyText="Vacío."
      noResultsText="No hay resultados."
      filtered={false}
      {...props}
    />,
  )
  return handlers
}

describe('ListPanel', () => {
  it('mockup filters, and reports every change', async () => {
    const handlers = renderPanel()
    const search = screen.getByRole('searchbox', { name: 'Buscar registros' })
    expect(search.getAttribute('placeholder')).toBe('Buscar registros...')
    await userEvent.type(search, 'a')
    expect(handlers.search).toHaveBeenCalledWith('a')
    await userEvent.selectOptions(screen.getByRole('combobox', { name: 'Filtrar registros' }), 'X')
    expect(handlers.filter).toHaveBeenCalledWith('X')
  })

  it('footer with the count and no pagination when there is a single page', () => {
    renderPanel()
    expect(screen.getByText('Mostrando 1 registros')).toBeTruthy()
    expect(screen.queryByRole('navigation', { name: 'Paginación' })).toBeNull()
  })

  it('Anterior/Siguiente with more than one page', async () => {
    const handlers = renderPanel({ data: createPage([{ id: '1', name: 'Uno' }], { page: 1, totalPages: 3, totalElements: 41 }) })
    const nav = screen.getByRole('navigation', { name: 'Paginación' })
    await userEvent.click(within(nav).getByRole('button', { name: 'Siguiente' }))
    await userEvent.click(within(nav).getByRole('button', { name: 'Anterior' }))
    expect(handlers.pageChange.mock.calls).toEqual([[2], [0]])
  })

  it('initially empty and without results with filters', () => {
    renderPanel({ data: createPage([]) })
    expect(screen.getByText('Vacío.')).toBeTruthy()
  })

  it('"No hay resultados." when there are filters', () => {
    renderPanel({ data: createPage([]), filtered: true })
    expect(screen.getByText('No hay resultados.')).toBeTruthy()
  })

  it('error inside the panel with Reintentar', async () => {
    const handlers = renderPanel({ data: undefined, errorMessage: 'Falló.' })
    expect(screen.getByRole('alert').textContent).toContain('Falló.')
    await userEvent.click(screen.getByRole('button', { name: 'Reintentar' }))
    expect(handlers.retry).toHaveBeenCalledOnce()
    // The filters are still available.
    expect(screen.getByRole('searchbox', { name: 'Buscar registros' })).toBeTruthy()
  })

  it('skeleton rows during the first load', () => {
    renderPanel({ data: undefined, loading: true })
    expect(screen.getByRole('status').textContent).toBe('Cargando…')
    expect(screen.queryByText(/Mostrando/)).toBeNull()
  })
})
