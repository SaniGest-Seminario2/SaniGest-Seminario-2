import { useEffect, useState } from 'react'
import { flushSync } from 'react-dom'
import { language, spanishTranslator, translator, type Namespace } from './index'

/**
 * `t` de lo que se ve en pantalla y también se imprime para un cliente: en pantalla, el idioma del usuario; en el papel,
 * siempre español. El navegador avisa justo antes de imprimir (también con Ctrl+P) y hay que pintar en ese instante.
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
