import { useSearchParams } from 'react-router'

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i

/**
 * An id (`customerId`, `supplierId`) in the URL. It does not fit in `useListQueryParams` (its filters are closed
 * lists): it is read separately and, when it changes, it returns to the first page like the other filters. A value
 * that is not a UUID is ignored.
 */
export function useUuidParam(name: string): [string | undefined, (id: string | undefined) => void] {
  const [params, setParams] = useSearchParams()
  const raw = params.get(name)
  return [raw && UUID.test(raw) ? raw : undefined, (id) => setParams((current) => {
    const next = new URLSearchParams(current)
    if (id) next.set(name, id)
    else next.delete(name)
    next.delete('page')
    return next
  })]
}
