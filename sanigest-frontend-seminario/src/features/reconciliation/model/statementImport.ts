import { columnTexts, type ImportColumn } from '@/features/data-import/model/columns'
import type { ImportSpec } from '@/features/data-import/model/importer'
import { AMBIGUOUS_AMOUNT, amountOf, dateOf, hasDecimalComma, INVALID_DATE } from '@/features/data-import/model/values'
import { DATE_IN_FUTURE, NOT_AN_AMOUNT } from '@/features/shared-ledger/model/openingBalance'
import { translator } from '@/shared/i18n'
import { formatBusinessDate, todayIso } from '@/shared/lib/businessDate'
import { toCents } from '@/shared/lib/decimal'
import { NORMALIZED_MONEY } from '@/shared/lib/money'
import type { StatementRow } from './types'

const t = translator('reconciliation')
const common = translator('common')

const text = translator('imports')
export const AMOUNT_REQUIRED = t('amountRequired')
export const BOTH_AMOUNTS = t('bothAmounts')
const REQUIRED = common('required')
const MAX_DESCRIPTION = 200
const MAX_REFERENCE = 50

export type StatementField = 'date' | 'description' | 'reference' | 'debit' | 'credit' | 'amount'

/** `05/12/2026 10:33`: algunos bancos añaden la hora. */
const day = (text: string) => dateOf(text.split(' ')[0])
/** Los mismos espacios que quita el servidor: de eso depende reconocer dos líneas iguales. */
const collapse = (text: string, max: number) => text.replace(/\s+/g, ' ').trim().slice(0, max).trim()

export const STATEMENT_COLUMNS: readonly ImportColumn<StatementField>[] = [
  {
    field: 'date', ...columnTexts('statementDate'), required: true, width: 14, example: '15/12/2026',
    show: (text) => { const date = day(text); return date ? formatBusinessDate(date) : text },
  },
  { field: 'description', ...columnTexts('statementDescription'), required: true, width: 44, example: text('example_statementDescription') },
  { field: 'reference', ...columnTexts('statementReference'), width: 22, text: true, example: '451823' },
  { field: 'debit', ...columnTexts('statementDebit'), width: 16, example: '475.25' },
  { field: 'credit', ...columnTexts('statementCredit'), width: 16, example: '' },
  { field: 'amount', ...columnTexts('statementAmount'), width: 16, example: '' },
]

/** `-475.25`, `(475.25)` y `475.25-` son una salida. */
function signedAmount(text: string): { negative: boolean; amount: string } {
  const match = /^(?:RD\$\s*)?(?:-\s*(.+)|\((.+)\)|(.+?)\s*-)$/i.exec(text)
  return { negative: match !== null, amount: amountOf((match?.[1] ?? match?.[2] ?? match?.[3] ?? text).trim()) }
}

export function parseStatement(values: Record<StatementField, string>, today = todayIso()): { request: StatementRow } | { errors: Partial<Record<StatementField, string>> } {
  const errors: Partial<Record<StatementField, string>> = {}
  const date = day(values.date)
  if (!values.date) errors.date = REQUIRED
  else if (!date) errors.date = INVALID_DATE
  else if (date > today) errors.date = DATE_IN_FUTURE
  const description = collapse(values.description, MAX_DESCRIPTION)
  if (!description) errors.description = REQUIRED

  const read = { debit: signedAmount(values.debit), credit: signedAmount(values.credit), amount: signedAmount(values.amount) }
  for (const field of ['debit', 'credit', 'amount'] as const) {
    if (hasDecimalComma(values[field])) errors[field] = AMBIGUOUS_AMOUNT
    else if (read[field].amount !== '' && !NORMALIZED_MONEY.test(read[field].amount)) errors[field] = NOT_AN_AMOUNT
  }
  // Hay bancos que rellenan con 0 la columna que no aplica.
  const has = (field: 'debit' | 'credit' | 'amount') => toCents(read[field].amount) !== 0n
  let amount = ''
  if (!errors.debit && !errors.credit && !errors.amount) {
    if (has('debit') && has('credit')) errors.debit = BOTH_AMOUNTS
    else if (has('debit')) amount = `-${read.debit.amount}`
    else if (has('credit')) amount = read.credit.amount
    else if (has('amount')) amount = `${read.amount.negative ? '-' : ''}${read.amount.amount}`
    else errors.amount = AMOUNT_REQUIRED
  }
  if (Object.keys(errors).length > 0 || !date) return { errors }
  return { request: { date, description, reference: collapse(values.reference, MAX_REFERENCE) || null, amount, occurrence: 1 } }
}

export const statementImport: ImportSpec<StatementField, StatementRow> = {
  columns: STATEMENT_COLUMNS,
  parse: (values) => parseStatement(values),
  identity: ({ date, description, reference, amount }) => ({ key: [date, amount, reference ?? '', description].join('|'), field: 'description' }),
  // Dos comisiones iguales del mismo día son dos líneas, no un error.
  repeated: (row, occurrence) => ({ ...row, occurrence }),
}
