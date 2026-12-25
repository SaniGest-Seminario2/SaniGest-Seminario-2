/** Navegación entre un listado (`/customers`, `/suppliers`, `/products`, `/purchases`), la ficha de un registro y su edición. */

/** Estado de navegación que lleva la URL del listado, con sus filtros y su página, para poder volver a ella. */
export type FromList = { from: string }

/** Estado con el que la edición abre la ficha tras guardar. */
export type SavedState = { saved?: boolean }

/** URL del listado de origen, o el listado sin filtros si se entró por un enlace directo. */
export function listPathFrom(state: unknown, listPath: string): string {
  const from = (state as Partial<FromList> | null)?.from
  return typeof from === 'string' && (from === listPath || from.startsWith(`${listPath}?`)) ? from : listPath
}

/** Si la ruta es de un registro concreto (ficha o edición, no el alta), su listado; si no, null. */
export function recordListPath(pathname: string): string | null {
  const match = /^(\/(?:customers|suppliers|products|purchases\/received|purchases))\/(?!(?:new|received)\/?$)[^/]+(?:\/edit)?\/?$/.exec(pathname)
  return match ? match[1] : null
}
