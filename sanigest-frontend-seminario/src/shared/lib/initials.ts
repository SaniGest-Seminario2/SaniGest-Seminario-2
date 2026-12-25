/** Iniciales de las dos primeras palabras de un nombre, para el recuadro que lo acompaña. */
export function initials(name: string): string {
  return name.split(/\s+/).filter(Boolean).slice(0, 2).map((w) => w[0]).join('').toUpperCase() || '?'
}
