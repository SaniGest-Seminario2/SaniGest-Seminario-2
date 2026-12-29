/** Texto con partes en negrita entre `**`: así una frase traducida sigue siendo una sola clave. */
export function StrongText({ children }: { children: string }) {
  return children.split('**').map((part, i) => (i % 2 ? <strong key={i}>{part}</strong> : part))
}
