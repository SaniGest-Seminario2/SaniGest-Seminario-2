import { screen } from '@testing-library/react'
import { resources } from '@/shared/i18n'

/** Para las pruebas de un módulo en inglés: los textos que solo son de un idioma y los que quedaron sin traducir. */

/** Los ejemplos de las plantillas de Excel no salen en pantalla y coinciden con datos de prueba. */
const textsOf = (language: keyof typeof resources) => new Set(Object.values(resources[language])
  .flatMap((ns) => Object.entries(ns) as [string, string][]).filter(([key]) => !key.startsWith('example_')).map(([, text]) => text))
const [allSpanish, allEnglish] = [textsOf('es'), textsOf('en')]

export const english = new Set([...allEnglish].filter((text) => !allSpanish.has(text)))
/** También son datos de prueba: los nombres de un cliente, un almacén y una cuenta. */
const DATA = ['Consumidor final', 'Almacén principal', 'Tarjetas por liquidar']
const spanish = new Set([...allSpanish].filter((text) => !allEnglish.has(text) && !text.includes('{{') && !DATA.includes(text)))

/** Textos y etiquetas de la pantalla que son, tal cual, los del español. Lo impreso (`Emisor`) no se ve. */
export function leftInSpanish(): string[] {
  const main = screen.getByRole('main')
  const texts: string[] = []
  const walker = document.createTreeWalker(main, NodeFilter.SHOW_TEXT)
  while (walker.nextNode()) texts.push(walker.currentNode.textContent ?? '')
  main.querySelectorAll('[aria-label], [placeholder], [title]').forEach((el) =>
    ['aria-label', 'placeholder', 'title'].forEach((name) => texts.push(el.getAttribute(name) ?? '')))
  return texts.map((text) => text.trim()).filter((text) => spanish.has(text))
}
