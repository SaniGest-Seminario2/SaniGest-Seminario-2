/** Navigation among a list (`/customers`, `/suppliers`, `/products`, `/purchases`), a record's page and its edit. */

/** Navigation state that carries the list's URL, with its filters and its page, to be able to return to it. */
export type FromList = { from: string }

/** State the edit opens the record with after saving. */
export type SavedState = { saved?: boolean }

/** URL of the list it came from, or the list without filters if it was entered through a direct link. */
export function listPathFrom(state: unknown, listPath: string): string {
  const from = (state as Partial<FromList> | null)?.from
  return typeof from === 'string' && (from === listPath || from.startsWith(`${listPath}?`)) ? from : listPath
}

/** If the route belongs to a specific record (its page, its edit or its variants, not the creation), its list; if not, null. */
export function recordListPath(pathname: string): string | null {
  const match = /^(\/(?:customers|suppliers|products|purchases\/received|purchases))\/(?!(?:new|received)\/?$)[^/]+(?:\/edit|\/variants\/new)?\/?$/.exec(pathname)
  return match ? match[1] : null
}
