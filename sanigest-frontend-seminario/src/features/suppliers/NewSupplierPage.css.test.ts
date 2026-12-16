/// <reference types="node" />
// Se lee el CSS como texto: los CSS Modules no se aplican en jsdom.
import { readFileSync } from 'node:fs'
import { describe, expect, it } from 'vitest'

const css = readFileSync(new URL('./NewSupplierPage.module.css', import.meta.url), 'utf8')
const rule = (selector: string) => new RegExp(`\\n${selector.replace(/[.[\]]/g, '\\$&')} \\{([^}]*)\\}`).exec(css)?.[1] ?? ''

describe('Proveedores: estilos de la maqueta', () => {
  it('`.factura-panel`, `.factura-general`, `.proveedor-seccion` y `.proveedor-ancho`', () => {
    expect(rule('.panel')).toContain('padding: 28px')
    expect(rule('.general')).toContain('grid-template-columns: repeat(2, minmax(0, 1fr))')
    expect(rule('.section')).toContain('margin-top: 26px')
    expect(rule('.section')).toContain('border-top: 1px solid var(--color-border)')
    expect(rule('.wide')).toContain('grid-column: 1 / -1')
  })

  it('en móvil: una columna y 16px de relleno', () => {
    expect(css).toMatch(/max-width: 800px\)\s*\{\s*\.general\s*\{\s*grid-template-columns: 1fr;/)
    expect(css).toMatch(/max-width: 700px\)\s*\{\s*\.panel\s*\{\s*padding: 16px;/)
  })
})
