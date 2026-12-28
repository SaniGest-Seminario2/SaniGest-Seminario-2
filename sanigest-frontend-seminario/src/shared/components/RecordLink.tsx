import type { ReactNode } from 'react'
import { Link, useLocation } from 'react-router'
import type { FromList } from '@/shared/lib/recordNavigation'

/** Nombre o número de un registro en su listado: abre la ficha, que vuelve al listado con los mismos filtros. */
export function RecordLink({ to, children }: { to: string; children: ReactNode }) {
  const { pathname, search } = useLocation()
  const from: FromList = { from: pathname + search }
  return <Link to={to} state={from}>{children}</Link>
}
