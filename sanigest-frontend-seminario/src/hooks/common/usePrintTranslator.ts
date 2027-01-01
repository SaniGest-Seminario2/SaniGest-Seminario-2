import { useEffect, useState } from 'react'
import { flushSync } from 'react-dom'
import { language, paperLanguage, TAX_LANGUAGE, translatorIn, type Language, type Namespace } from '@/shared/i18n/index'

/**
 * `t` of what is seen on screen and also printed: on screen, the user's language; on paper, the company's, or that of
 * the tax authority if it is a `taxDocument` (invoice, credit note). The browser gives notice right before printing (also
 * with Ctrl+P) and it has to be painted at that instant.
 */
export function usePrintTranslator<N extends Namespace>(namespace: N, { taxDocument = false } = {}) {
  const [printed, setPrinted] = useState<Language | null>(null)
  useEffect(() => {
    const start = () => flushSync(() => setPrinted(taxDocument ? TAX_LANGUAGE : paperLanguage()))
    const end = () => setPrinted(null)
    window.addEventListener('beforeprint', start)
    window.addEventListener('afterprint', end)
    return () => {
      window.removeEventListener('beforeprint', start)
      window.removeEventListener('afterprint', end)
    }
  }, [taxDocument])
  return translatorIn(printed ?? language, namespace)
}
