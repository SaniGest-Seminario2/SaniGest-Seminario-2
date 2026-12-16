// @vitest-environment jsdom
import { act, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { describe, expect, it } from 'vitest'
import { useListQueryParams } from './useListQueryParams'

const STATUSES = ['ACTIVE', 'INACTIVE'] as const

function Harness() {
  const list = useListQueryParams({ statuses: STATUSES, debounceMs: 50 })
  return (
    <>
      <input aria-label="buscar" value={list.searchText} onChange={(e) => list.setSearchText(e.target.value)} />
      <output aria-label="estado">{JSON.stringify({ q: list.q, status: list.status ?? null, page: list.page, hasFilters: list.hasFilters })}</output>
      <button onClick={() => list.setStatus('INACTIVE')}>inactivos</button>
      <button onClick={() => list.setPage(list.page + 1)}>siguiente</button>
    </>
  )
}

function setup(url: string) {
  const router = createMemoryRouter([{ path: '/list', element: <Harness /> }], { initialEntries: [url] })
  render(<RouterProvider router={router} />)
  const state = () => JSON.parse(screen.getByLabelText('estado').textContent ?? '{}') as Record<string, unknown>
  return { router, state }
}

describe('useListQueryParams', () => {
  it('lee q, status y page de la URL e ignora los valores inválidos', () => {
    expect(setup('/list?q=%20sol%20&status=INACTIVE&page=2').state()).toEqual({ q: 'sol', status: 'INACTIVE', page: 2, hasFilters: true })
  })

  it('valores inválidos equivalen a los por defecto', () => {
    expect(setup('/list?status=active&page=-1').state()).toEqual({ q: '', status: null, page: 0, hasFilters: false })
  })

  it('aplica la búsqueda tras el debounce, recortada, y vuelve a la primera página', async () => {
    const { router, state } = setup('/list?page=3')
    await userEvent.type(screen.getByLabelText('buscar'), '  ofi ')
    expect(state().q).toBe('')
    await waitFor(() => expect(state().q).toBe('ofi'))
    expect(router.state.location.search).toBe('?q=ofi')
    expect(state().page).toBe(0)
  })

  it('cambiar el estado vuelve a la primera página; paginar conserva los filtros', async () => {
    const { router } = setup('/list?q=sol&page=2')
    await userEvent.click(screen.getByText('inactivos'))
    expect(router.state.location.search).toBe('?q=sol&status=INACTIVE')
    await userEvent.click(screen.getByText('siguiente'))
    expect(router.state.location.search).toBe('?q=sol&status=INACTIVE&page=1')
  })

  it('si la URL cambia desde fuera, el buscador se sincroniza', async () => {
    const { router } = setup('/list?q=sol')
    expect((screen.getByLabelText('buscar') as HTMLInputElement).value).toBe('sol')
    await act(() => router.navigate('/list?q=luna'))
    expect((screen.getByLabelText('buscar') as HTMLInputElement).value).toBe('luna')
  })
})
