import { EXPENSE_CATEGORY_LABELS, type ExpenseCategory } from '@/features/purchases/model/types'
import { csvAmount, csvContent, escapeCsv } from '@/shared/lib/csv'
import { fromCents, signedCents, subtractMoney } from '@/shared/lib/decimal'
import type { CashFlow, CashFlowActivity, CategoryTotal, IncomeStatement } from './types'

/** Una fila del reporte. Lo que resta va en negativo: cada subtotal es la suma de lo que tiene encima. */
export type StatementRow = { label: string; amount?: string; kind: 'heading' | 'line' | 'subtotal' | 'total' }

const negative = (amount: string) => subtractMoney('0.00', amount)
const line = (label: string, amount: string): StatementRow => ({ label, amount, kind: 'line' })
const lines = (list: readonly CategoryTotal[], sign: 1 | -1, labelOf = (category: string) => category) =>
  list.map(({ category, total }) => line(labelOf(category), sign === 1 ? total : negative(total)))

/** Una categoría más nueva que el frontend se muestra con su código. */
const expenseLabel = (category: string) => EXPENSE_CATEGORY_LABELS[category as ExpenseCategory] ?? category

export function incomeRows(s: IncomeStatement): StatementRow[] {
  const others = [...lines(s.otherIncome, 1), ...lines(s.otherExpenses, -1)]
  return [
    line('Ventas', s.sales),
    line('Descuentos', negative(s.discounts)),
    { label: 'Ventas netas', amount: s.netSales, kind: 'subtotal' },
    line('Costo de ventas', negative(s.costOfSales)),
    { label: 'Utilidad bruta', amount: s.grossProfit, kind: 'subtotal' },
    { label: 'Gastos operativos', kind: 'heading' },
    ...lines(s.expenses, -1, expenseLabel),
    { label: 'Total de gastos operativos', amount: negative(s.totalExpenses), kind: 'subtotal' },
    { label: 'Utilidad operativa', amount: s.operatingProfit, kind: 'subtotal' },
    ...(others.length > 0 ? [{ label: 'Otros ingresos y egresos', kind: 'heading' } as const, ...others] : []),
    { label: 'Utilidad antes de impuestos', amount: s.profitBeforeTax, kind: 'total' },
  ]
}

const activityRows = (title: string, net: string, a: CashFlowActivity): StatementRow[] => [
  { label: title, kind: 'heading' },
  ...lines(a.income, 1),
  ...lines(a.expense, -1),
  { label: net, amount: a.net, kind: 'subtotal' },
]

export function cashFlowRows(f: CashFlow): StatementRow[] {
  return [
    ...activityRows('Actividades de operación', 'Efectivo neto de operación', f.operating),
    ...activityRows('Actividades de inversión', 'Efectivo neto de inversión', f.investing),
    ...activityRows('Actividades de financiamiento', 'Efectivo neto de financiamiento', f.financing),
    { label: 'Variación neta de efectivo', amount: f.net, kind: 'total' },
    ...(f.openingBalance !== null && f.closingBalance !== null
      ? [line('Saldo inicial de las cuentas', f.openingBalance), line('Saldo final de las cuentas', f.closingBalance)] : []),
  ]
}

/** Los saldos solo cuentan lo que lleva cuenta, desde su saldo de partida: pueden no explicar toda la variación. */
export const balancesMatch = ({ net, openingBalance, closingBalance }: CashFlow): boolean =>
  openingBalance === null || closingBalance === null || fromCents(signedCents(closingBalance) - signedCents(openingBalance)) === net

export const statementCsv = (rows: readonly StatementRow[]): string => csvContent(
  ['Concepto', 'Importe'], rows.map((r) => [escapeCsv(r.label), r.amount === undefined ? escapeCsv('') : csvAmount(r.amount)]),
)
