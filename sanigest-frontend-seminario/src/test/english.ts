import { screen } from '@testing-library/react'
import { ISSUER } from '@/features/invoices/model/printedTexts'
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

/** On-screen texts and labels that match the Spanish ones exactly. The print-only issuer header is skipped: it stays in Spanish on paper. */
export function leftInSpanish(): string[] {
  const main = screen.getByRole('main')
  const texts: string[] = []
  const walker = document.createTreeWalker(main, NodeFilter.SHOW_TEXT)
  while (walker.nextNode()) {
    const node = walker.currentNode
    if (!node.parentElement?.closest(`[aria-label="${ISSUER}"]`)) texts.push(node.textContent ?? '')
  }
  main.querySelectorAll('[aria-label], [placeholder], [title]').forEach((el) =>
    ['aria-label', 'placeholder', 'title'].forEach((name) => texts.push(el.getAttribute(name) ?? '')))
  return texts.map((text) => text.trim()).filter((text) => spanish.has(text))
}
