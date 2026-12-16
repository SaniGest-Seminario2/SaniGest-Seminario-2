// @vitest-environment jsdom
import { render, screen } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { DetailList } from './DetailList'

describe('DetailList', () => {
  it('respeta el orden y muestra "Sin datos" para null o vacío', () => {
    render(<DetailList items={[{ label: 'B', value: 'uno' }, { label: 'A', value: null }, { label: 'C', value: '  ' }]} />)
    expect(screen.getAllByRole('term').map((dt) => dt.textContent)).toEqual(['B', 'A', 'C'])
    expect(screen.getAllByRole('definition').map((dd) => dd.textContent)).toEqual(['uno', 'Sin datos', 'Sin datos'])
  })
})
