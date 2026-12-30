import { columnTexts, type ImportColumn } from '@/features/data-import/model/columns'
import { AMBIGUOUS_AMOUNT, amountOf, dateOf, hasDecimalComma, INVALID_DATE, restoreZeros } from '@/features/data-import/model/values'
import { translator } from '@/shared/i18n'
import { formatBusinessDate, todayIso } from '@/shared/lib/businessDate'
import { toCents } from '@/shared/lib/decimal'
import { normalizeTaxId } from '@/shared/lib/dominicanTaxId'
import { NORMALIZED_MONEY } from '@/shared/lib/money'

const t = translator('ledger')
const common = translator('common')

/** What was already owed when SaniGest started being used: it is collected or paid the same, but it is not a sale or a purchase. */
export const OPENING_BALANCE = t('openingBalance')
export const IMPORT_OPENING = t('importOpening')

const REQUIRED = common('required')
export const DATE_IN_FUTURE = common('dateInFuture')
export const DUE_BEFORE_DATE = t('dueBeforeInvoice')
export const NOT_AN_AMOUNT = t('notAnAmount')
export const POSITIVE = common('amountPositive')
export const ITBIS_OVER_BALANCE = t('itbisOverBalance')
const MAX_NUMBER = 20

export type OpeningField = 'number' | 'date' | 'dueDate' | 'balance' | 'itbis'
export type OpeningValues = { number: string; date: string; dueDate: string | null; balance: string; itbis: string | null }

const showDate = (text: string) => formatBusinessDate(dateOf(text)) === '—' ? text : formatBusinessDate(dateOf(text))

/** Columns common to what customers owe and what is owed to suppliers. */
export const OPENING_COLUMNS: readonly ImportColumn<OpeningField>[] = [
  { field: 'number', ...columnTexts('invoiceNumber'), required: true, width: 20, text: true, example: '2026-0415' },
  { field: 'date', ...columnTexts('invoiceDate'), required: true, width: 18, example: '15/11/2026', show: showDate },
  { field: 'dueDate', ...columnTexts('dueDate'), width: 20, example: '15/12/2026', show: showDate },
  { field: 'balance', ...columnTexts('balance'), required: true, width: 18, example: '11800.00' },
  { field: 'itbis', ...columnTexts('includedItbis'), width: 24, example: '1800.00' },
]

/** The same texts as the server. The errors go with the name of the file's column. */
export function readOpening(values: Record<OpeningField, string>, today = todayIso()): { values: OpeningValues } | { errors: Partial<Record<OpeningField, string>> } {
  const errors: Partial<Record<OpeningField, string>> = {}
  if (!values.number) errors.number = REQUIRED
  else if (values.number.length > MAX_NUMBER) errors.number = common('maxLength', { max: MAX_NUMBER })

  const date = dateOf(values.date)
  if (!values.date) errors.date = REQUIRED
  else if (!date) errors.date = INVALID_DATE
  else if (date > today) errors.date = DATE_IN_FUTURE
  const dueDate = dateOf(values.dueDate)
  if (values.dueDate && !dueDate) errors.dueDate = INVALID_DATE
  else if (date && dueDate && dueDate < date) errors.dueDate = DUE_BEFORE_DATE

  const balance = amountOf(values.balance)
  const itbis = amountOf(values.itbis)
  for (const [field, amount] of [['balance', balance], ['itbis', itbis]] as const) {
    if (hasDecimalComma(values[field])) errors[field] = AMBIGUOUS_AMOUNT
    else if (amount !== '' && !NORMALIZED_MONEY.test(amount)) errors[field] = NOT_AN_AMOUNT
  }
  if (balance === '') errors.balance = REQUIRED
  else if (!errors.balance && toCents(balance) === 0n) errors.balance = POSITIVE
  if (!errors.balance && !errors.itbis && itbis !== '' && toCents(itbis) > toCents(balance)) errors.itbis = ITBIS_OVER_BALANCE

  if (Object.keys(errors).length > 0 || !date) return { errors }
  return { values: { number: values.number, date, dueDate, balance, itbis: itbis || null } }
}

/** Document and name the customer or the supplier is searched with; the document rules. */
export const partyOf = (taxId: string, name: string) => ({ taxId: normalizeTaxId(restoreZeros(taxId)) || null, name: name || null })

/** The server recognizes a balance by the person and the number, ignoring case. */
export const openingKey = (taxId: string | null, name: string | null, number: string) => `${taxId ?? name}|${number}`.toLowerCase()
