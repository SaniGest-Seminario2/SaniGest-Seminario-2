import { useEffect, useState } from 'react'
import { flushSync } from 'react-dom'
import { language, spanishTranslator, translator, type Namespace } from './index'

/**
 * `t` of what is seen on screen and also printed for a customer: on screen, the user's language; on paper, always
 * Spanish. The browser gives notice right before printing (also with Ctrl+P) and it has to be painted at that instant.
 */
export function usePrintTranslator<N extends Namespace>(namespace: N) {
  const [printing, setPrinting] = useState(false)
  useEffect(() => {
    if (language === 'es') return
    const start = () => flushSync(() => setPrinting(true))
    const end = () => setPrinting(false)
    window.addEventListener('beforeprint', start)
    window.addEventListener('afterprint', end)
    return () => {
      window.removeEventListener('beforeprint', start)
      window.removeEventListener('afterprint', end)
    }
  }, [])
  return printing ? spanishTranslator(namespace) : translator(namespace)
}
