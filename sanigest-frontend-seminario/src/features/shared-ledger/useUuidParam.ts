import { useSearchParams } from 'react-router'

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i

/**
 * Un id (`customerId`, `supplierId`) en la URL. No cabe en `useListQueryParams` (sus filtros son listas cerradas): se
 * lee aparte y, al cambiar, vuelve a la primera página igual que los demás filtros. Un valor que no es UUID se ignora.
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
