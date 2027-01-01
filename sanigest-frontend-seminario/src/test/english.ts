import { screen } from '@testing-library/react'
import { ISSUER } from '@/services/invoices/printedTexts'
import { resources } from '@/shared/i18n'

/** For a module's tests in English: the texts that only belong to one language and the ones left untranslated. */

/** The examples of the Excel templates do not appear on screen and match test data. */
const textsOf = (language: keyof typeof resources) => new Set(Object.values(resources[language])
  .flatMap((namespace) => Object.entries(namespace) as [string, string][]).filter(([key]) => !key.startsWith('example_')).map(([, text]) => text))
const [allSpanish, allEnglish] = [textsOf('es'), textsOf('en')]

export const english = new Set([...allEnglish].filter((text) => !allSpanish.has(text)))
/** They are test data too: the names of a customer, a store and an account. */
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
  main.querySelectorAll('[aria-label], [placeholder], [title]').forEach((element) =>
    ['aria-label', 'placeholder', 'title'].forEach((name) => texts.push(element.getAttribute(name) ?? '')))
  return texts.map((text) => text.trim()).filter((text) => spanish.has(text))
}
