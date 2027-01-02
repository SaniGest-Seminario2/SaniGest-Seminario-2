import type { ReactNode } from 'react'
import { Link, useLocation } from 'react-router'
import type { FromList } from '@/shared/lib/recordNavigation'

/** Name or number of a record in its list: it opens the record, which returns to the list with the same filters. */
export function RecordLink({ to, children }: { to: string; children: ReactNode }) {
  const { pathname, search } = useLocation()
  const from: FromList = { from: pathname + search }
  return <Link to={to} state={from}>{children}</Link>
}
