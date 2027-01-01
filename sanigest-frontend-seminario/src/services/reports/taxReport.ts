import type { Schemas } from '@/types/api'
import { addMonths } from './monthClosing'

/** Common to the DGII's submission forms (606, 607 and 608). */
export type TaxReportParams = { companyId: number; month: string }
/** The TXT, as the server writes it. */
export type TaxReportFile = Schemas['TaxReportFileBody']

const OFFERED = 24
/** From the current month backwards. */
export const offeredMonths = (today: string): string[] =>
  Array.from({ length: OFFERED }, (_, index) => addMonths(today.slice(0, 7), -index))
/** The previous month is filed. */
export const defaultMonth = (today: string): string => addMonths(today.slice(0, 7), -1)
/** The three are submitted no later than the 15th of the following month (Norma 07-2018). */
export const dueDate = (month: string): string => `${addMonths(month, 1)}-15`
