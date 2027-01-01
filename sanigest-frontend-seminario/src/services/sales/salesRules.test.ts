import { describe, expect, it, vi } from 'vitest'
import { averageOf, summaryOf } from '@/mocks/sales'
import { BOM, collectSales, CSV_MAX_ROWS, escapeCsv, salesCsv } from './salesCsv'
import { periodOf, periodRange } from './period'
import type { Sale, SalesPage } from '@/types/sales'

/** Wednesday 23/12/2026, 11:00 in Santo Domingo. */
const NOW = new Date('2026-12-23T15:00:00Z')

describe('quick period selector (America/Santo_Domingo)', () => {
  it('today, week from Monday to Sunday, month, previous month and year', () => {
    expect(periodRange('today', NOW)).toEqual({ from: '2026-12-23', to: '2026-12-23' })
    expect(periodRange('week', NOW)).toEqual({ from: '2026-12-21', to: '2026-12-27' })
    expect(periodRange('month', NOW)).toEqual({ from: '2026-12-01', to: '2026-12-31' })
    expect(periodRange('lastMonth', NOW)).toEqual({ from: '2026-11-01', to: '2026-11-30' })
    expect(periodRange('year', NOW)).toEqual({ from: '2026-01-01', to: '2026-12-31' })
  })

  it("uses the company's day, not UTC: on 1/1 at 02:00 UTC it is still 31/12 in Santo Domingo", () => {
    const lateNight = new Date('2027-01-01T02:00:00Z')
    expect(periodRange('today', lateNight)).toEqual({ from: '2026-12-31', to: '2026-12-31' })
    expect(periodRange('month', lateNight)).toEqual({ from: '2026-12-01', to: '2026-12-31' })
    expect(periodRange('year', lateNight)).toEqual({ from: '2026-01-01', to: '2026-12-31' })
  })

  it('boundaries: Sunday ends the week, January goes to the previous December, leap February', () => {
    expect(periodRange('week', new Date('2026-12-27T15:00:00Z'))).toEqual({ from: '2026-12-21', to: '2026-12-27' })
    expect(periodRange('week', new Date('2026-12-28T15:00:00Z'))).toEqual({ from: '2026-12-28', to: '2027-01-03' })
    expect(periodRange('lastMonth', new Date('2027-01-15T15:00:00Z'))).toEqual({ from: '2026-12-01', to: '2026-12-31' })
    expect(periodRange('month', new Date('2028-02-10T15:00:00Z'))).toEqual({ from: '2028-02-01', to: '2028-02-29' })
  })

  it('recognizes the period of a range; if it does not match, it is custom', () => {
    expect(periodOf({ from: '2026-12-01', to: '2026-12-31' }, NOW)).toBe('month')
    expect(periodOf({ from: '2026-12-01', to: '2026-12-30' }, NOW)).toBeNull()
    expect(periodOf({ from: '2026-12-01' }, NOW)).toBeNull()
  })
})

const createSale = (changes: Partial<Sale> = {}): Sale => ({
  invoiceId: 'id', number: 'FAC-000001', ncf: 'B0200000001', receiptType: 'CONSUMIDOR_FINAL', customerId: 'c',
  customerName: 'Ana', issueDate: '2026-12-01', paymentCondition: 'CREDIT', total: '1500.50', credited: '0.00', collected: '500.00',
  balance: '1000.50', paymentStatus: 'PARTIAL', ...changes,
})

describe('CSV', () => {
  it('UTF-8 BOM, ";" separator, CRLF, unformatted amounts and ISO date', () => {
    const csv = salesCsv([createSale()])
    expect(csv.startsWith(BOM)).toBe(true)
    const [header, row] = csv.slice(1).split('\r\n')
    expect(header).toBe('"Factura";"NCF";"Cliente";"Fecha";"Condición";"Total";"Acreditado";"Cobrado";"Saldo";"Estado de pago"')
    expect(row).toBe('"FAC-000001";"B0200000001";"Ana";"2026-12-01";"Crédito";"1500.50";"0.00";"500.00";"1000.50";"Parcial"')
  })

  it('escapes quotes and neutralizes formulas (leading =, +, -, @)', () => {
    expect(escapeCsv('Taller "El Sol"')).toBe('"Taller ""El Sol"""')
    expect(escapeCsv('=HYPERLINK("x")')).toBe(`"'=HYPERLINK(""x"")"`)
    expect(escapeCsv('+1')).toBe(`"'+1"`)
    expect(escapeCsv('-2+3')).toBe(`"'-2+3"`)
    expect(escapeCsv('@SUM(A1)')).toBe(`"'@SUM(A1)"`)
    expect(escapeCsv('Ana = B')).toBe('"Ana = B"')
    expect(salesCsv([createSale({ customerName: '=cmd|"/c calc"!A1' })])).toContain(`"'=cmd|""/c calc""!A1"`)
  })

  const pageOf = (page: number, total: number, size = 100): SalesPage => ({
    items: Array.from({ length: Math.max(0, Math.min(size, total - page * size)) }, (_, index) => createSale({ invoiceId: `${page}-${index}` })),
    page, size, totalElements: total, totalPages: Math.ceil(total / size),
    summary: { total: '0.00', cash: '0.00', credit: '0.00', count: total, averageTicket: '0.00', outstanding: '0.00' },
  })

  it('goes through every page up to the maximum number of rows', async () => {
    const fetchPage = vi.fn(async (page: number) => pageOf(page, 250))
    const result = await collectSales(fetchPage)
    expect(fetchPage.mock.calls.map(([part]) => part)).toEqual([0, 1, 2])
    expect(result).toMatchObject({ ok: true })
    expect(result.ok && result.rows.length).toBe(250)
    const exact = await collectSales(async (page) => pageOf(page, CSV_MAX_ROWS))
    expect(exact.ok && exact.rows.length).toBe(CSV_MAX_ROWS)
  })

  it('with more than 5,000 rows it stops after the first page', async () => {
    const fetchPage = vi.fn(async (page: number) => pageOf(page, CSV_MAX_ROWS + 1))
    expect(await collectSales(fetchPage)).toEqual({ ok: false, total: CSV_MAX_ROWS + 1 })
    expect(fetchPage).toHaveBeenCalledTimes(1)
  })
})

describe('mock summary (decimal arithmetic)', () => {
  it('average ticket HALF_UP to 2 decimals; "0.00" without sales', () => {
    expect(averageOf('10.00', 3)).toBe('3.33')
    expect(averageOf('0.05', 2)).toBe('0.03')
    expect(averageOf('20.00', 3)).toBe('6.67')
    expect(averageOf('0.00', 0)).toBe('0.00')
  })

  it('separates cash and credit and adds the balance without floating point', () => {
    expect(summaryOf([
      createSale({ paymentCondition: 'CASH', total: '0.10', collected: '0.10', balance: '0.00', paymentStatus: 'PAID' }),
      createSale({ total: '0.20', collected: '0.00', balance: '0.20', paymentStatus: 'PENDING' }),
    ])).toEqual({ total: '0.30', cash: '0.10', credit: '0.20', count: 2, averageTicket: '0.15', outstanding: '0.20' })
    expect(summaryOf([])).toEqual({ total: '0.00', cash: '0.00', credit: '0.00', count: 0, averageTicket: '0.00', outstanding: '0.00' })
  })
})
