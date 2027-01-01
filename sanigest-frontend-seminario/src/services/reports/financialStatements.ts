import { categoryLabel } from '@/services/movements/labels'
import { EXPENSE_CATEGORY_LABELS, type ExpenseCategory } from '@/types/purchases'
import { translator } from '@/shared/i18n'
import { csvAmount, csvContent, escapeCsv } from '@/shared/lib/csv'
import { fromCents, signedCents, subtractMoney } from '@/shared/lib/decimal'
import type { CashFlow, CashFlowActivity, IncomeStatement, MovementTotal } from '@/types/reports'

const t = translator('reports')
const doc = translator('documents')

/** A row of the report. What subtracts goes as negative: each subtotal is the sum of what is above it. */
export type StatementRow = { label: string; amount?: string; kind: 'heading' | 'line' | 'subtotal' | 'total' }

const negate = (amount: string) => subtractMoney('0.00', amount)
const toRow = (label: string, amount: string): StatementRow => ({ label, amount, kind: 'line' })
const toRows = (list: readonly MovementTotal[], sign: 1 | -1) =>
  list.map(({ category, total }) => toRow(categoryLabel(category), sign === 1 ? total : negate(total)))

/** A category newer than the frontend is shown with its code. */
const expenseLabel = (category: string) => EXPENSE_CATEGORY_LABELS[category as ExpenseCategory] ?? category

export function incomeRows(incomeStatement: IncomeStatement): StatementRow[] {
  const others = [...toRows(incomeStatement.otherIncome, 1), ...toRows(incomeStatement.otherExpenses, -1)]
  return [
    toRow(t('sales'), incomeStatement.sales),
    toRow(doc('discounts'), negate(incomeStatement.discounts)),
    { label: t('netSales'), amount: incomeStatement.netSales, kind: 'subtotal' },
    toRow(t('costOfSales'), negate(incomeStatement.costOfSales)),
    { label: t('grossProfit'), amount: incomeStatement.grossProfit, kind: 'subtotal' },
    { label: t('operatingExpenses'), kind: 'heading' },
    ...incomeStatement.expenses.map(({ category, total }) => toRow(expenseLabel(category), negate(total))),
    { label: t('totalOperatingExpenses'), amount: negate(incomeStatement.totalExpenses), kind: 'subtotal' },
    { label: t('operatingProfit'), amount: incomeStatement.operatingProfit, kind: 'subtotal' },
    ...(others.length > 0 ? [{ label: t('otherItems'), kind: 'heading' } as const, ...others] : []),
    { label: t('profitBeforeTax'), amount: incomeStatement.profitBeforeTax, kind: 'total' },
  ]
}

const activityRows = (title: string, net: string, cashFlowActivity: CashFlowActivity): StatementRow[] => [
  { label: title, kind: 'heading' },
  ...toRows(cashFlowActivity.income, 1),
  ...toRows(cashFlowActivity.expense, -1),
  { label: net, amount: cashFlowActivity.net, kind: 'subtotal' },
]

export function cashFlowRows(cashFlow: CashFlow): StatementRow[] {
  return [
    ...activityRows(t('operatingActivities'), t('operatingNet'), cashFlow.operating),
    ...activityRows(t('investingActivities'), t('investingNet'), cashFlow.investing),
    ...activityRows(t('financingActivities'), t('financingNet'), cashFlow.financing),
    { label: t('netCashChange'), amount: cashFlow.net, kind: 'total' },
    ...(cashFlow.openingBalance !== null && cashFlow.closingBalance !== null
      ? [toRow(t('openingCash'), cashFlow.openingBalance), toRow(t('closingCash'), cashFlow.closingBalance)] : []),
  ]
}

/** The balances only count what has an account, from its opening balance: they may not explain the whole variation. */
export const balancesMatch = ({ net, openingBalance, closingBalance }: CashFlow): boolean =>
  openingBalance === null || closingBalance === null || fromCents(signedCents(closingBalance) - signedCents(openingBalance)) === net

export const statementCsv = (rows: readonly StatementRow[]): string => csvContent(
  [doc('concept'), t('amount')], rows.map((row) => [escapeCsv(row.label), row.amount === undefined ? escapeCsv('') : csvAmount(row.amount)]),
)
