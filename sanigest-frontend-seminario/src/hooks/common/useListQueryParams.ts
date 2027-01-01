import { isIsoDate } from '@/shared/lib/businessDate'
import { useCallback, useEffect, useState } from 'react'
import { useSearchParams } from 'react-router'

/** Same as the gateway: `page` 0..10000 and `q` of up to 100 characters. */
export const LIST_MAX_PAGE = 10_000
export const LIST_SEARCH_MAX = 100
export const LIST_SEARCH_DEBOUNCE_MS = 400

type QueryFilters = Record<string, string>

type ListQueryOptions<S extends string, F extends QueryFilters, D extends string = never> = {
  /** Values accepted for `status`; any other in the URL is ignored (it is the same as "Todos"). */
  statuses?: readonly S[]
  /** Other filters of the list: name of the parameter and its accepted values, with the same rule as `status`. */
  filters?: { readonly [K in keyof F]: readonly F[K][] }
  /** Date filters (`from`, `to`): only valid `YYYY-MM-DD` dates are accepted. */
  dates?: readonly D[]
  debounceMs?: number
}

export type ListQueryParams<S extends string, F extends QueryFilters = Record<never, string>, D extends string = never> = {
  /** Applied search (the URL's, already trimmed): it is the one sent to the server. */
  q: string
  status: S | undefined
  filters: Partial<F>
  dates: Partial<Record<D, string>>
  page: number
  /** Text of the search box while typing; it is applied to `q` after the debounce. */
  searchText: string
  setSearchText: (text: string) => void
  setStatus: (status: S | undefined) => void
  setFilter: <K extends keyof F & string>(name: K, value: F[K] | undefined) => void
  setDate: (name: D, value: string | undefined) => void
  setPage: (page: number) => void
  /** There is a search or some filter: it decides between "No hay resultados" and the initial empty state. */
  hasFilters: boolean
}

/**
 * State of a paginated list in the URL (`q`, `status`, `page` and its own filters): it survives reloading, can be shared and
 * back/forward work. The search belongs to the server, which is why it is applied with debounce (one query, not one per keystroke)
 * and replaces the history entry instead of stacking one per word. Changing a filter returns to the first page. Invalid values in
 * the URL are ignored instead of causing a 400.
 */
export function useListQueryParams<S extends string = never, F extends QueryFilters = Record<never, string>, D extends string = never>({
  statuses = [], filters: allowed, dates: dateNames = [], debounceMs = LIST_SEARCH_DEBOUNCE_MS,
}: ListQueryOptions<S, F, D>): ListQueryParams<S, F, D> {
  const [params, setParams] = useSearchParams()
  const trimmedSearch = (params.get('q') ?? '').trim().slice(0, LIST_SEARCH_MAX)
  const rawStatus = params.get('status')
  const status = statuses.includes(rawStatus as S) ? (rawStatus as S) : undefined
  const filters: Partial<F> = {}
  for (const name in allowed) {
    const value = allowed[name].find((allowedValue) => allowedValue === params.get(name))
    if (value !== undefined) filters[name] = value
  }
  const dates: Partial<Record<D, string>> = {}
  for (const name of dateNames) {
    const value = params.get(name)
    if (value !== null && isIsoDate(value)) dates[name] = value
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

  const [searchText, setSearchText] = useState(trimmedSearch)
  // If the URL changes from outside (back/forward, a link), the search box is synchronized with it.
  const [appliedQ, setAppliedQ] = useState(trimmedSearch)
  if (trimmedSearch !== appliedQ) {
    setAppliedQ(trimmedSearch)
    if (searchText.trim() !== trimmedSearch) setSearchText(trimmedSearch)
  }

  useEffect(() => {
    const text = searchText.trim().slice(0, LIST_SEARCH_MAX)
    if (text === trimmedSearch) return
    const id = setTimeout(() => update({ q: text }, true), debounceMs)
    return () => clearTimeout(id)
  }, [searchText, trimmedSearch, debounceMs, update])

  return {
    q: trimmedSearch,
    status,
    filters,
    page,
    searchText,
    setSearchText,
    setStatus: (next) => update({ status: next }),
    setFilter: (name, value) => update({ [name]: value }),
    setDate: (name, value) => update({ [name]: value }),
    dates,
    setPage: (next) => update({ page: next }),
    hasFilters: trimmedSearch !== '' || status !== undefined || Object.keys(filters).length > 0 || Object.keys(dates).length > 0,
  }
}
