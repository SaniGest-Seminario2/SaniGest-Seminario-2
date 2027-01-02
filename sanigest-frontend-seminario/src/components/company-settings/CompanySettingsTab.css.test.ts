/// <reference types="node" />
// The CSS is read as text: CSS Modules are not applied in jsdom.
import { readFileSync } from 'node:fs'
import { describe, expect, it } from 'vitest'

const css = readFileSync(new URL('./CompanySettingsTab.module.css', import.meta.url), 'utf8')
const readCssRule = (selector: string) => new RegExp(`\\n${selector.replace(/[\\.[\]]/g, '\\$&')} \\{([^}]*)\\}`).exec(css)?.[1] ?? ''

describe('Settings: mockup styles', () => {
  it('the form fills the panel in two columns, and in one on a phone', () => {
    expect(readCssRule('.grid')).toContain('grid-template-columns: repeat(2, minmax(0, 1fr))')
    expect(readCssRule('.form')).not.toContain('max-width')
    expect(css).toMatch(/@media \(max-width: 700px\) \{[^@]*\.grid \{\s*grid-template-columns: minmax\(0, 1fr\)/)
  })

  it('section title (`.sg-section-title`)', () => {
    expect(readCssRule('.sectionTitle')).toContain('margin: 24px 0 16px')
  })

  it('the subtab dots measure 6px', () => {
    expect(readCssRule('.dot')).toContain('width: 6px')
    expect(readCssRule('.dot')).toContain('height: 6px')
  })
})
