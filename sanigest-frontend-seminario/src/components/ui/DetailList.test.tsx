// @vitest-environment jsdom
import { render, screen } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { DetailList } from './DetailList'

describe('DetailList', () => {
  it('respects the order and shows "Sin datos" for null or empty', () => {
    render(<DetailList items={[{ label: 'B', value: 'uno' }, { label: 'A', value: null }, { label: 'C', value: '  ' }]} />)
    expect(screen.getAllByRole('term').map((dt) => dt.textContent)).toEqual(['B', 'A', 'C'])
    expect(screen.getAllByRole('definition').map((dd) => dd.textContent)).toEqual(['uno', 'Sin datos', 'Sin datos'])
  })
})
