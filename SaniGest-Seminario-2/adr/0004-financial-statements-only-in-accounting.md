# 0004. Only accounting-service computes financial statements

**Status:** accepted. It takes effect when task `ACC-07` of `TODO.md` is finished; until then, analytics-service computes the income statement.

## Context

analytics-service already shows an income statement, calculated from sales, purchases and expenses. accounting-service will have the ledger,
with everything else that changes the profit: depreciation, payroll, adjustments and entries written by the accountant.

If both calculated the profit, they would give different figures, and nobody would know which one is right.

## Decision

- The income statement, the balance sheet, the trial balance and the cash flow come only from accounting-service, from posted entries.
- analytics-service keeps the dashboard: trends, best sellers, forecast and alerts. Its figures are for managing the business, not for filing.
- When `ACC-07` ships, the income statement of analytics-service is removed, not kept next to the new one.

## Consequences

- There is one figure for the profit of a period, and it can be followed down to its entries and documents.
- The financial statements include only what has been posted. An event that waits or fails has to be visible, or the statement would be
  incomplete without saying so.
- The figures start on the date the company starts its accounting (D8 in `TODO.md`).
