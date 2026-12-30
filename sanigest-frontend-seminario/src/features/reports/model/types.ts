/** Financial reports (the backend's docs/report-api.md). Money as decimal text with 2 decimals. */

export type ReportRange = { from: string; to: string }
export type ReportParams = ReportRange & { companyId: number }
export type CategoryTotal = { category: string; total: string }

/** Accrued and without ITBIS. */
export type IncomeStatement = {
  range: ReportRange
  sales: string
  discounts: string
  netSales: string
  costOfSales: string
  grossProfit: string
  /** `category` is the purchases code (`ELECTRICITY`), from highest to lowest. */
  expenses: CategoryTotal[]
  totalExpenses: string
  operatingProfit: string
  /** Manual operating movements, with their category as text. */
  otherIncome: CategoryTotal[]
  totalOtherIncome: string
  otherExpenses: CategoryTotal[]
  totalOtherExpenses: string
  profitBeforeTax: string
  /** Sales of products without a cost in their record or any purchase: they subtract no cost. */
  uncosted: { sales: string; products: number }
}

export type CashFlowActivity = {
  income: CategoryTotal[]
  expense: CategoryTotal[]
  totalIncome: string
  totalExpense: string
  net: string
}

export type CashFlow = {
  range: ReportRange
  operating: CashFlowActivity
  investing: CashFlowActivity
  financing: CashFlowActivity
  net: string
  /** `null` if no account has a balance in the period. */
  openingBalance: string | null
  closingBalance: string | null
}
