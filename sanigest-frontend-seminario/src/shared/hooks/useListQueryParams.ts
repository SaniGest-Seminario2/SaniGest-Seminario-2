import { useCallback, useEffect, useState } from 'react'
import { useSearchParams } from 'react-router'

/** Igual que el gateway: `page` 0..10000 y `q` de hasta 100 caracteres. */
export const LIST_MAX_PAGE = 10_000
export const LIST_SEARCH_MAX = 100
export const LIST_SEARCH_DEBOUNCE_MS = 400

type Filters = Record<string, string>

type Options<S extends string, F extends Filters> = {
  /** Valores admitidos para `status`; cualquier otro en la URL se ignora (equivale a "Todos"). */
  statuses?: readonly S[]
  /** Otros filtros del listado: nombre del parámetro y sus valores admitidos, con la misma regla que `status`. */
  filters?: { readonly [K in keyof F]: readonly F[K][] }
  debounceMs?: number
}

export type ListQueryParams<S extends string, F extends Filters = Record<never, string>> = {
  /** Búsqueda aplicada (la de la URL, ya recortada): es la que se envía al servidor. */
  q: string
  status: S | undefined
  filters: Partial<F>
  page: number
  /** Texto del buscador mientras se escribe; se aplica a `q` tras el debounce. */
  searchText: string
  setSearchText: (text: string) => void
  setStatus: (status: S | undefined) => void
  setFilter: <K extends keyof F & string>(name: K, value: F[K] | undefined) => void
  setPage: (page: number) => void
  /** Hay búsqueda o algún filtro: decide entre "No hay resultados" y el vacío inicial. */
  hasFilters: boolean
}

/**
 * Estado de un listado paginado en la URL (`q`, `status`, `page` y los filtros propios): sobrevive al recargar, se puede compartir y
 * atrás/adelante funcionan. La búsqueda es del servidor, por eso se aplica con debounce (una consulta, no una por
 * tecla) y reemplaza la entrada del historial en vez de apilar una por palabra. Cambiar un filtro vuelve a la
 * primera página. Los valores inválidos de la URL se ignoran en vez de provocar un 400.
 */
export function useListQueryParams<S extends string = never, F extends Filters = Record<never, string>>({
  statuses = [], filters: allowed, debounceMs = LIST_SEARCH_DEBOUNCE_MS,
}: Options<S, F>): ListQueryParams<S, F> {
  const [params, setParams] = useSearchParams()
  const q = (params.get('q') ?? '').trim().slice(0, LIST_SEARCH_MAX)
  const rawStatus = params.get('status')
  const status = statuses.includes(rawStatus as S) ? (rawStatus as S) : undefined
  const filters: Partial<F> = {}
  for (const name in allowed) {
    const value = allowed[name].find((v) => v === params.get(name))
    if (value !== undefined) filters[name] = value
  }
  const rawPage = Number(params.get('page') ?? '0')
  const page = Number.isInteger(rawPage) && rawPage >= 0 && rawPage <= LIST_MAX_PAGE ? rawPage : 0

  const update = useCallback((changes: Record<string, string | number | undefined>, replace = false) => {
    setParams((current) => {
      const next = new URLSearchParams(current)
      for (const [key, value] of Object.entries(changes)) {
        if (value === undefined || value === '' || (key === 'page' && value === 0)) next.delete(key)
        else next.set(key, String(value))
      }
      if (!('page' in changes)) next.delete('page')
      return next
    }, { replace })
  }, [setParams])

  const [searchText, setSearchText] = useState(q)
  // Si la URL cambia desde fuera (atrás/adelante, un enlace), el buscador se sincroniza con ella.
  const [appliedQ, setAppliedQ] = useState(q)
  if (q !== appliedQ) {
    setAppliedQ(q)
    if (searchText.trim() !== q) setSearchText(q)
  }

  useEffect(() => {
    const text = searchText.trim().slice(0, LIST_SEARCH_MAX)
    if (text === q) return
    const id = setTimeout(() => update({ q: text }, true), debounceMs)
    return () => clearTimeout(id)
  }, [searchText, q, debounceMs, update])

  return {
    q,
    status,
    filters,
    page,
    searchText,
    setSearchText,
    setStatus: (next) => update({ status: next }),
    setFilter: (name, value) => update({ [name]: value }),
    setPage: (next) => update({ page: next }),
    hasFilters: q !== '' || status !== undefined || Object.keys(filters).length > 0,
  }
}
