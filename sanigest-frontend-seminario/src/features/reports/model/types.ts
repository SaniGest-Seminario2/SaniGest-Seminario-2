import type { Schemas } from '@/shared/api'

/** Financial reports (the backend's docs/report-api.md). Money as decimal text with 2 decimals. */

export type ReportRange = Schemas['ReportBodies.Range']
export type ReportParams = ReportRange & { companyId: number }
/** By category of the expenses recorded as purchases. */
export type CategoryTotal = Schemas['ReportBodies.CategoryTotal']
/** By category of the money that came in or went out. */
export type MovementTotal = Schemas['ReportBodies.MovementTotal']

/** Accrued and without ITBIS. */
export type IncomeStatement = Schemas['ReportBodies.IncomeStatement']

export type CashFlowActivity = Schemas['ReportBodies.Activity']

export type CashFlow = Schemas['ReportBodies.CashFlow']
