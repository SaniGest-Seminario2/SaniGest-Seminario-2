/// <reference types="node" />
// Se lee el CSS como texto: los CSS Modules no se aplican en jsdom.
import { readFileSync } from 'node:fs'
import { describe, expect, it } from 'vitest'

/** Bug: el contenido aparecía centrado en vertical. `.main` debe empezar arriba (como `main` de la maqueta). */
describe('AppLayout: área de contenido', () => {
  const css = readFileSync(new URL('./AppLayout.module.css', import.meta.url), 'utf8')
  const main = /\n\.main \{([^}]*)\}/.exec(css)?.[1] ?? ''

  it('tiene el ancho y el relleno de la maqueta', () => {
    expect(main).toContain('max-width: 1480px')
    expect(main).toContain('padding: 31px 30px')
    expect(main).toMatch(/margin: 0 auto;/)
  })

  it('no centra el contenido en vertical', () => {
    expect(main).not.toMatch(/place-items|align-items|justify-content|min-height|margin: auto/)
  })
})
