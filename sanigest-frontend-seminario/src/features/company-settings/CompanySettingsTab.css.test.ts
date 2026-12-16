/// <reference types="node" />
// Se lee el CSS como texto: los CSS Modules no se aplican en jsdom.
import { readFileSync } from 'node:fs'
import { describe, expect, it } from 'vitest'

const css = readFileSync(new URL('./CompanySettingsTab.module.css', import.meta.url), 'utf8')
const rule = (selector: string) => new RegExp(`\\n${selector.replace(/[.[\]]/g, '\\$&')} \\{([^}]*)\\}`).exec(css)?.[1] ?? ''

describe('Configuración: estilos de la maqueta', () => {
  it('el formulario va en una sola columna (`.form-grid` sin columnas)', () => {
    expect(rule('.grid')).toContain('display: grid')
    expect(css).not.toContain('grid-template-columns')
  })

  it('título de sección (`.sg-section-title`) y casillas con la etiqueta arriba', () => {
    expect(rule('.sectionTitle')).toContain('margin: 24px 0 16px')
    expect(rule('.checkLabel')).toContain('display: grid')
  })

  it('los puntos de las subpestañas miden 6px', () => {
    expect(rule('.dot')).toContain('width: 6px')
    expect(rule('.dot')).toContain('height: 6px')
  })
})
