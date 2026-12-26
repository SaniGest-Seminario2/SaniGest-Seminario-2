import { addMonths } from './monthClosing'

/** Común a los formatos de envío de la DGII (606, 607 y 608). */
export type TaxReportParams = { companyId: number; month: string }
/** El TXT, como lo escribe el servidor. */
export type TaxReportFile = { fileName: string; content: string; records: number }

const OFFERED = 24
/** Del mes en curso hacia atrás. */
export const offeredMonths = (today: string): string[] =>
  Array.from({ length: OFFERED }, (_, i) => addMonths(today.slice(0, 7), -i))
/** Se declara el mes anterior. */
export const defaultMonth = (today: string): string => addMonths(today.slice(0, 7), -1)
/** Los tres se envían a más tardar el 15 del mes siguiente (Norma 07-2018). */
export const dueDate = (month: string): string => `${addMonths(month, 1)}-15`
