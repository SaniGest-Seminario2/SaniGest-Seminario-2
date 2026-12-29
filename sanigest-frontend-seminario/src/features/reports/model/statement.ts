import { categoryLabel } from '@/features/movements/model/serverTexts'
import { EXPENSE_CATEGORY_LABELS, type ExpenseCategory } from '@/features/purchases/model/types'
import { translator } from '@/shared/i18n'
import { csvAmount, csvContent, escapeCsv } from '@/shared/lib/csv'
import { fromCents, signedCents, subtractMoney } from '@/shared/lib/decimal'
import type { CashFlow, CashFlowActivity, CategoryTotal, IncomeStatement } from './types'

const t = translator('reports')
const doc = translator('documents')

/** Una fila del reporte. Lo que resta va en negativo: cada subtotal es la suma de lo que tiene encima. */
export type StatementRow = { label: string; amount?: string; kind: 'heading' | 'line' | 'subtotal' | 'total' }

const negative = (amount: string) => subtractMoney('0.00', amount)
const line = (label: string, amount: string): StatementRow => ({ label, amount, kind: 'line' })
const lines = (list: readonly CategoryTotal[], sign: 1 | -1, labelOf = categoryLabel as (category: string) => string) =>
  list.map(({ category, total }) => line(labelOf(category), sign === 1 ? total : negative(total)))

/** Una categoría más nueva que el frontend se muestra con su código. */
const expenseLabel = (category: string) => EXPENSE_CATEGORY_LABELS[category as ExpenseCategory] ?? category

export function incomeRows(s: IncomeStatement): StatementRow[] {
  const others = [...lines(s.otherIncome, 1), ...lines(s.otherExpenses, -1)]
  return [
    line(t('sales'), s.sales),
    line(doc('discounts'), negative(s.discounts)),
    { label: t('netSales'), amount: s.netSales, kind: 'subtotal' },
    line(t('costOfSales'), negative(s.costOfSales)),
    { label: t('grossProfit'), amount: s.grossProfit, kind: 'subtotal' },
    { label: t('operatingExpenses'), kind: 'heading' },
    ...lines(s.expenses, -1, expenseLabel),
    { label: t('totalOperatingExpenses'), amount: negative(s.totalExpenses), kind: 'subtotal' },
    { label: t('operatingProfit'), amount: s.operatingProfit, kind: 'subtotal' },
    ...(others.length > 0 ? [{ label: t('otherItems'), kind: 'heading' } as const, ...others] : []),
    { label: t('profitBeforeTax'), amount: s.profitBeforeTax, kind: 'total' },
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
    ...activityRows(t('operatingActivities'), t('operatingNet'), f.operating),
    ...activityRows(t('investingActivities'), t('investingNet'), f.investing),
    ...activityRows(t('financingActivities'), t('financingNet'), f.financing),
    { label: t('netCashChange'), amount: f.net, kind: 'total' },
    ...(f.openingBalance !== null && f.closingBalance !== null
      ? [line(t('openingCash'), f.openingBalance), line(t('closingCash'), f.closingBalance)] : []),
  ]
}

/** Los saldos solo cuentan lo que lleva cuenta, desde su saldo de partida: pueden no explicar toda la variación. */
export const balancesMatch = ({ net, openingBalance, closingBalance }: CashFlow): boolean =>
  openingBalance === null || closingBalance === null || fromCents(signedCents(closingBalance) - signedCents(openingBalance)) === net

export const statementCsv = (rows: readonly StatementRow[]): string => csvContent(
  [doc('concept'), t('amount')], rows.map((r) => [escapeCsv(r.label), r.amount === undefined ? escapeCsv('') : csvAmount(r.amount)]),
)
