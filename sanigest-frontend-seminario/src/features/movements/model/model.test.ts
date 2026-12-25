import { describe, expect, it } from 'vitest'
import { summaryOf } from '@/mocks/movements'
import { barWidths, fileSize, signedAmount } from './format'
import { movementFormDefaults, movementSchema, SAME_ACCOUNT, supportProblem, toMovementRequest, type MovementFormValues } from './schemas'
import { SUPPORT_MAX_BYTES, type MovementRow } from './types'

const TODAY = '2026-12-23'
const row = (changes: Partial<MovementRow> = {}): MovementRow => ({
  id: '1', number: 'REC-000001', date: '2026-12-01', concept: 'Cobro', category: 'Ventas', type: 'INCOME', origin: 'COLLECTION',
  method: 'TRANSFER', amount: '1500.50', voided: false, ...changes,
})

describe('importe', () => {
  it('"+" en ingresos, "−" en egresos y sin signo en transferencias', () => {
    expect(signedAmount({ type: 'INCOME', amount: '54870.00' })).toBe('+ RD$ 54,870.00')
    expect(signedAmount({ type: 'EXPENSE', amount: '21450.00' })).toBe('− RD$ 21,450.00')
    expect(signedAmount({ type: 'INTERNAL_TRANSFER', amount: '5000.00' })).toBe('RD$ 5,000.00')
  })

  it('las barras se miden contra el mayor importe, sin dividir por cero', () => {
    expect(barWidths(['200.00', '50.00', '0.00'])).toEqual([100, 25, 0])
    expect(barWidths(['0.00'])).toEqual([0])
    expect(barWidths([])).toEqual([])
  })
})

describe('soporte', () => {
  const file = (changes: Partial<Pick<File, 'name' | 'type' | 'size'>> = {}) =>
    supportProblem({ name: 'recibo.pdf', type: 'application/pdf', size: SUPPORT_MAX_BYTES, ...changes })

  it('solo PDF, PNG o JPEG, de 1 byte a 5 MB', () => {
    expect(file()).toBeNull()
    expect(file({ type: 'image/png' })).toBeNull()
    expect(file({ type: 'text/html' })).toContain('PDF, PNG o JPEG')
    expect(file({ size: SUPPORT_MAX_BYTES + 1 })).toContain('5 MB')
    expect(file({ size: 0 })).toContain('vacío')
    expect(file({ name: 'a'.repeat(151) })).toContain('150')
  })

  it('tamaño legible', () => {
    expect([1, 348_160, 1_258_291].map(fileSize)).toEqual(['1 KB', '340 KB', '1.2 MB'])
  })
})

describe('validación', () => {
  const errorsOf = (changes: Partial<MovementFormValues>) => {
    const base = { ...movementFormDefaults(TODAY), concept: 'Aporte', account: 'GENERAL_CASH', amount: '10.00' }
    const result = movementSchema({ today: TODAY }).safeParse({ ...base, ...changes })
    return Object.fromEntries((result.error?.issues ?? []).map((i) => [String(i.path[0]), i.message]))
  }

  it('concepto y cuenta obligatorios; importe mayor que 0; fecha no futura', () => {
    expect(errorsOf({})).toEqual({})
    expect(errorsOf({ concept: '  ' })).toHaveProperty('concept')
    expect(errorsOf({ account: '' })).toHaveProperty('account')
    expect(errorsOf({ amount: '' })).toHaveProperty('amount')
    expect(errorsOf({ amount: '0.00' })).toHaveProperty('amount')
    expect(errorsOf({ amount: '1.005' })).toHaveProperty('amount')
    expect(errorsOf({ date: '2026-12-24' })).toHaveProperty('date')
    expect(errorsOf({ date: '' })).toHaveProperty('date')
  })

  it('referencia obligatoria con transferencia o cheque; límites de texto', () => {
    expect(errorsOf({ method: 'TRANSFER' })).toHaveProperty('reference')
    expect(errorsOf({ method: 'CHECK' })).toHaveProperty('reference')
    expect(errorsOf({ method: 'CARD' })).toEqual({})
    expect(errorsOf({ reference: 'x'.repeat(51) })).toHaveProperty('reference')
    expect(errorsOf({ notes: 'x'.repeat(501) })).toHaveProperty('notes')
  })

  it('transferencia interna: destino obligatorio y distinto; no exige referencia ni categoría', () => {
    const transfer = { type: 'INTERNAL_TRANSFER', category: '', method: 'TRANSFER' } as const
    expect(Object.keys(errorsOf(transfer))).toEqual(['destinationAccount'])
    expect(errorsOf({ ...transfer, destinationAccount: 'GENERAL_CASH' })).toEqual({ destinationAccount: SAME_ACCOUNT })
    expect(errorsOf({ ...transfer, destinationAccount: 'PETTY_CASH' })).toEqual({})
  })

  it('el cuerpo no lleva lo que el tipo oculta, aunque se hubiera escrito antes', () => {
    const values = {
      ...movementFormDefaults(TODAY), concept: 'X', account: 'GENERAL_CASH', destinationAccount: 'PETTY_CASH', party: 'Ana', amount: '10.00',
    }
    expect(toMovementRequest({ ...values, type: 'INTERNAL_TRANSFER' })).toEqual({
      type: 'INTERNAL_TRANSFER', date: TODAY, concept: 'X', account: 'GENERAL_CASH', destinationAccount: 'PETTY_CASH',
      reference: null, amount: '10.00', notes: null,
    })
    expect(toMovementRequest(values)).not.toHaveProperty('destinationAccount')
  })
})

describe('summary del mock', () => {
  it('excluye las transferencias de los totales y de los gráficos, y suma sin coma flotante', () => {
    expect(summaryOf([
      row({ amount: '0.10' }), row({ amount: '0.20' }),
      row({ type: 'EXPENSE', category: 'Servicios', amount: '1.00', date: '2026-12-02' }),
      row({ type: 'INTERNAL_TRANSFER', category: null, amount: '999.00', date: '2026-12-03' }),
    ])).toEqual({
      income: '0.30', expense: '1.00', net: '-0.70', openingBalance: null, closingBalance: null,
      byDay: [{ day: '2026-12-01', income: '0.30', expense: '0.00' }, { day: '2026-12-02', income: '0.00', expense: '1.00' }],
      expensesByCategory: [{ category: 'Servicios', total: '1.00' }], categories: ['Servicios', 'Ventas'],
    })
  })
})
