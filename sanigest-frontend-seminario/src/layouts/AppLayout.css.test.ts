/// <reference types="node" />
// The CSS is read as text: CSS Modules are not applied in jsdom.
import { readFileSync } from 'node:fs'
import { describe, expect, it } from 'vitest'

/** Bug: the content appeared vertically centered. `.main` must start at the top (like the mockup's `main`). */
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
