/// <reference types="node" />
// The CSS is read as text: CSS Modules are not applied in jsdom.
import { readFileSync } from 'node:fs'
import { describe, expect, it } from 'vitest'

const css = readFileSync(new URL('./CompanySettingsTab.module.css', import.meta.url), 'utf8')
const readCssRule = (selector: string) => new RegExp(`\\n${selector.replace(/[\\.[\]]/g, '\\$&')} \\{([^}]*)\\}`).exec(css)?.[1] ?? ''

describe('Settings: mockup styles', () => {
  it('the form goes in a single column (`.form-grid` without columns)', () => {
    expect(readCssRule('.grid')).toContain('display: grid')
    expect(css).not.toContain('grid-template-columns')
  })

  it('section title (`.sg-section-title`) and inputs with the label above', () => {
    expect(readCssRule('.sectionTitle')).toContain('margin: 24px 0 16px')
    expect(readCssRule('.checkLabel')).toContain('display: grid')
  })

  it('the subtab dots measure 6px', () => {
    expect(readCssRule('.dot')).toContain('width: 6px')
    expect(readCssRule('.dot')).toContain('height: 6px')
  })
})
