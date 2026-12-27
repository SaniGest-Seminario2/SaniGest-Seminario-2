/** Reportes financieros (docs/report-api.md del backend). Dinero como texto decimal con 2 decimales. */

export type ReportRange = { from: string; to: string }
export type ReportParams = ReportRange & { companyId: number }
export type CategoryTotal = { category: string; total: string }

/** Devengado y sin ITBIS. */
export type IncomeStatement = {
  range: ReportRange
  sales: string
  discounts: string
  netSales: string
  costOfSales: string
  grossProfit: string
  /** `category` es el código de compras (`ELECTRICITY`), de mayor a menor. */
  expenses: CategoryTotal[]
  totalExpenses: string
  operatingProfit: string
  /** Movimientos manuales de operación, con su categoría en texto. */
  otherIncome: CategoryTotal[]
  totalOtherIncome: string
  otherExpenses: CategoryTotal[]
  totalOtherExpenses: string
  profitBeforeTax: string
  /** Ventas de productos sin costo en su ficha ni ninguna compra: no restan costo. */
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
  /** `null` si ninguna cuenta tiene saldo en el período. */
  openingBalance: string | null
  closingBalance: string | null
}
