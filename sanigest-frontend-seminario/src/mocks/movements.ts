import { delay, http, HttpResponse } from 'msw'
import { methodLabel } from '@/services/movements/format'
import { accountLabel } from '@/services/shared-ledger/accountLabel'
import { categoryLabel, conceptLabel } from '@/services/movements/labels'
import {
  accountSchema, movementSchema, startingBalanceSchema, supportProblem, toMovementRequest, voidSchema,
} from '@/schemas/movements'
import {
  MOVEMENT_CATEGORIES, MOVEMENT_ORIGINS, MOVEMENT_TYPES, ORIGIN_LABELS, PAYMENT_METHODS, TYPE_LABELS, type CreateMovementRequest,
  type MovementDetail, type MovementRow, type MovementsSummary,
} from '@/types/movements'
import type { AccountBalance, MoneyAccount, StartingBalance } from '@/types/moneyAccounts'
import { apiBaseUrl } from '@/shared/config/env'
import { translator } from '@/shared/i18n'
import { addDays, todayIso } from '@/shared/lib/businessDate'
import { csvAmount, csvContent, CSV_MAX_ROWS, escapeCsv, tooManyRowsMessage } from '@/shared/lib/csv'
import { addMoney, fromCents, subtractMoney, toCents } from '@/shared/lib/decimal'
import { companyOf, maskedConflict, dateParam, enumParam, normalizeText, MOCK_LATENCY_MS, NOT_FOUND, queryInt, respondWith } from './mockSupport'

/**
 * Simulated income and expenses backend: for the tests (MSW in Node) and, with VITE_MOCK_MOVEMENTS, in the
 * browser.
 *
 * It is **standalone**: its collections (`REC-9xxxxx`) and payments (`PAG-9xxxxx`) do not exist in accounts receivable or payable. It stores the
 * movements in memory per company. "Today" comes from `now` (injectable): the sample data is dated relative to it. The accounts start without an
 * opening balance, so the balances go as `null` until one is set.
 */

const t = translator('movements')
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i
export const MOCK_USER = 'Usuario de prueba'

type CompanyStore = {
  accounts: MoneyAccount[]
  /** By account id. */
  starting: Map<string, StartingBalance>
  rows: MovementDetail[]
  nextManual: number
  /** Key → movement of the first submission with it. */
  idempotency: Map<string, MovementDetail>
  /** File of the supporting document, by movement id. */
  files: Map<string, ArrayBuffer>
}
const store = new Map<number, CompanyStore>()

/** Movements reconciled with the bank (mocks/reconciliation.ts): they cannot be voided. */
export const reconciledIds = new Set<string>()
/** The company's accounts and movements, for the reconciliation. */
export const mockLedger = (companyId: number): { accounts: readonly MoneyAccount[]; rows: readonly MovementDetail[] } =>
  companyStore(companyId, todayIso(), 0)

/** Empties the memory (between tests). */
export function resetMovementsMock(): void {
  store.clear()
  reconciledIds.clear()
}

// === Sample data ===

const ACCOUNT_SEED = {
  GENERAL_CASH: { name: null, nameCode: 'GENERAL_CASH', type: 'CASH' }, PETTY_CASH: { name: null, nameCode: 'PETTY_CASH', type: 'CASH' },
  BANCO_POPULAR: { name: 'Banco Popular', nameCode: null, type: 'BANK' }, BANRESERVAS: { name: 'Banreservas', nameCode: null, type: 'BANK' },
  CARDS_RECEIVABLE: { name: null, nameCode: 'CARDS_RECEIVABLE', type: 'CARD' },
} as const satisfies Record<string, Pick<MoneyAccount, 'name' | 'nameCode' | 'type'>>
export type MockAccount = keyof typeof ACCOUNT_SEED
/** Id of an initial account of the mock (for the tests). */
export const accountIdOf = (companyId: number, account: MockAccount) =>
  `00000000-0000-4000-ac00-${String(companyId).padStart(4, '0')}${String(Object.keys(ACCOUNT_SEED).indexOf(account)).padStart(8, '0')}`

type SeedRow = Pick<MovementRow, 'origin' | 'type' | 'concept' | 'category' | 'method' | 'amount'>
  & Partial<Pick<MovementDetail, 'conceptCode' | 'sourceNumber' | 'party' | 'reference' | 'notes'>> & { account?: MockAccount; destinationAccount?: MockAccount }

/** A cycle of operations; it repeats {@link CYCLES} times backwards, with somewhat different amounts. */
const SEED: readonly SeedRow[] = [
  { origin: 'COLLECTION', type: 'INCOME', concept: null, conceptCode: 'COLLECTION', sourceNumber: 'FAC-900012', category: 'CUSTOMER_PAYMENT', method: 'TRANSFER', amount: '54870.00', party: 'Sarai Rodríguez', reference: 'TRX-88120' },
  { origin: 'SUPPLIER_PAYMENT', type: 'EXPENSE', concept: 'Compra equipos oficina', category: 'IT_EQUIPMENT', method: 'CHECK', amount: '21450.00', party: 'OfiCentro Dominicana', reference: 'CHK-0412' },
  { origin: 'MANUAL', type: 'INCOME', concept: 'Aporte para capital de trabajo', category: 'OWNER_CONTRIBUTION', method: 'TRANSFER', amount: '75000.00', account: 'BANCO_POPULAR', party: 'Luisa Gómez', reference: 'TRX-90233', notes: 'Acordado en la reunión de socios.' },
  { origin: 'MANUAL', type: 'INTERNAL_TRANSFER', concept: 'Reposición de caja chica', category: null, method: null, amount: '5000.00', account: 'GENERAL_CASH', destinationAccount: 'PETTY_CASH' },
  { origin: 'COLLECTION', type: 'INCOME', concept: null, conceptCode: 'COLLECTION', sourceNumber: 'FAC-900009', category: 'CUSTOMER_PAYMENT', method: 'CASH', amount: '12350.50', party: 'Carmen Báez' },
  { origin: 'SUPPLIER_PAYMENT', type: 'EXPENSE', concept: 'Mantenimiento de aires acondicionados', category: 'MAINTENANCE', method: 'CASH', amount: '8260.00', party: 'Servicios Técnicos del Este' },
  { origin: 'MANUAL', type: 'EXPENSE', concept: 'Comisión por manejo de cuenta', category: 'BANK_FEES', method: 'TRANSFER', amount: '475.25', account: 'BANRESERVAS', reference: 'COM-1207' },
  { origin: 'COLLECTION', type: 'INCOME', concept: null, conceptCode: 'COLLECTION', sourceNumber: 'FAC-900004', category: 'CUSTOMER_PAYMENT', method: 'CARD', amount: '9440.00', party: 'Comercial La Duarte' },
]
const CYCLES = 3
export const MOVEMENTS_SEED = SEED.length * CYCLES

const PREFIX = { COLLECTION: 'REC-9', CASH_SALE: 'FAC-9', SUPPLIER_PAYMENT: 'PAG-9', CASH_PURCHASE: 'CMP-9', CREDIT_NOTE_REFUND: 'NC-9', SUPPLIER_NOTE: 'NPR-9' } as const
const padNumber = (count: number, width: number) => String(count).padStart(width, '0')
/** Id of the mock's movement `index` (0 = the most recent) and of the source document (for the tests). */
export const movementIdOf = (companyId: number, index: number) => `00000000-0000-4000-d000-${padNumber(companyId, 4)}${padNumber(index, 8)}`
export const sourceIdOf = (companyId: number, index: number) => `00000000-0000-4000-d500-${padNumber(companyId, 4)}${padNumber(index, 8)}`
/** What a freshly recorded movement has: neither voided nor with a supporting document. */
const FRESH = { voided: false, voidReason: null, voidedBy: null, voidedAt: null, support: null } as const
const manualNumber = (count: number) => `MOV-${padNumber(count, 6)}`

function seedStore(companyId: number, today: string, extra: number): CompanyStore {
  const accountRef = (account?: MockAccount) => (account ? { id: accountIdOf(companyId, account), name: ACCOUNT_SEED[account].name, nameCode: ACCOUNT_SEED[account].nameCode } : null)
  const accounts = Object.entries(ACCOUNT_SEED).map(([key, value]) => ({ ...value, id: accountIdOf(companyId, key as MockAccount), active: true }))
  const current: CompanyStore = { accounts, starting: new Map(), rows: [], nextManual: 1, idempotency: new Map(), files: new Map() }
  // From oldest to most recent, so that the numbers are sequential. Two operations per day.
  for (let index = MOVEMENTS_SEED + extra - 1; index >= 0; index -= 1) {
    const row = SEED[index % SEED.length]
    const cycle = Math.floor(index / SEED.length)
    const date = addDays(today, -Math.floor(index / 2) * 2)
    const manual = row.origin === 'MANUAL'
    current.rows.push({
      id: movementIdOf(companyId, index),
      number: row.origin === 'MANUAL' ? manualNumber(current.nextManual) : `${PREFIX[row.origin]}${padNumber(MOVEMENTS_SEED + extra - index, 5)}`,
      date, concept: row.concept, conceptCode: row.conceptCode ?? null, sourceNumber: row.sourceNumber ?? null, category: row.category, type: row.type, origin: row.origin, method: row.method,
      amount: fromCents(toCents(row.amount) + BigInt(cycle % 10) * 12_575n),
      account: accountRef(row.account), destinationAccount: accountRef(row.destinationAccount), party: row.party ?? null,
      reference: row.reference ?? null, notes: row.notes ?? null, sourceId: manual ? null : sourceIdOf(companyId, index),
      createdBy: MOCK_USER, createdAt: `${date}T${index % 2 === 0 ? '15' : '14'}:00:00.000Z`, taxType: null, ...FRESH,
    })
    if (manual) current.nextManual += 1
  }
  return current
}

function companyStore(companyId: number, today: string, extra: number): CompanyStore {
  let current = store.get(companyId)
  if (!current) {
    current = seedStore(companyId, today, extra)
    store.set(companyId, current)
  }
  return current
}

// === Derived responses ===

const toRow = ({ id, number, date, concept, conceptCode, sourceNumber, category, type, origin, method, amount, voided }: MovementDetail): MovementRow =>
  ({ id, number, date, concept, conceptCode, sourceNumber, category, type, origin, method, amount, voided })

/** The same file as billing-service's `MovementCsv`, in the screen's language. The amount goes without a sign: the Tipo column gives it. */
const movementsCsv = (rows: readonly MovementDetail[]) => csvContent(
  t('csvHeaders').split('|'),
  rows.map((row) => [
    escapeCsv(row.number), escapeCsv(row.date), escapeCsv(conceptLabel(row)), escapeCsv(row.category && categoryLabel(row.category)), escapeCsv(TYPE_LABELS[row.type]),
    escapeCsv(ORIGIN_LABELS[row.origin]), escapeCsv(methodLabel(row)), csvAmount(row.amount), escapeCsv(row.account && accountLabel(row.account)),
    escapeCsv(row.destinationAccount && accountLabel(row.destinationAccount)), escapeCsv(t(row.voided ? 'voided' : 'csvActive')),
  ]))

const uniqueValues = <T extends string>(values: readonly (T | null)[]) => [...new Set(values.filter((value) => value !== null))]

/** `rows`, those of the filter; `scope`, the same ones without applying `category` (its options). Neither transfers nor voided ones add up. */
export function summaryOf(all: readonly MovementRow[], scope: readonly MovementRow[] = all): MovementsSummary {
  const rows = all.filter((movement) => !movement.voided)
  const totalOf = (type: MovementRow['type'], from: readonly MovementRow[] = rows) =>
    addMoney(...from.filter((movement) => movement.type === type).map((movement) => movement.amount))
  const flows = rows.filter((row) => row.type !== 'INTERNAL_TRANSFER')
  const expenses = rows.filter((row) => row.type === 'EXPENSE')
  const income = totalOf('INCOME')
  const expense = totalOf('EXPENSE')
  return {
    income, expense, net: subtractMoney(income, expense), openingBalance: null, closingBalance: null,
    byDay: uniqueValues(flows.map((flow) => flow.date)).sort().map((day) => {
      const ofDay = flows.filter((flow) => flow.date === day)
      return { day, income: totalOf('INCOME', ofDay), expense: totalOf('EXPENSE', ofDay) }
    }),
    expensesByCategory: uniqueValues(expenses.map((expense) => expense.category))
      .map((category) => ({ category, total: totalOf('EXPENSE', expenses.filter((expense) => expense.category === category)) }))
      .sort((left, right) => Number(toCents(right.total) - toCents(left.total)) || left.category.localeCompare(right.category)),
    categories: uniqueValues(scope.map((movement) => movement.category)).sort(),
  }
}

/** First the initial ones without a name of their own, then by name. */
const sortAccounts = (accounts: readonly MoneyAccount[]) => [...accounts].sort((left, right) =>
  Number(left.nameCode === null) - Number(right.nameCode === null) || accountLabel(left).localeCompare(accountLabel(right), 'es'))

/** Opening balance plus the movements from that day on, like `MoneyAccountService`. */
function balanceOf({ starting, rows }: CompanyStore, account: MoneyAccount, from = '', to = '9999-12-31'): AccountBalance {
  const start = starting.get(account.id)
  const base = { ...account, startingBalance: start?.amount ?? null, startingDate: start?.date ?? null }
  if (!start || start.date > to) return { ...base, openingBalance: null, closingBalance: null }
  const sumUntil = (keep: (date: string) => boolean) => fromCents(rows
    .filter((row) => !row.voided && row.date >= start.date && row.date <= to && keep(row.date))
    .reduce((sum, row) => {
      if (row.destinationAccount?.id === account.id || (row.account?.id === account.id && row.type === 'INCOME')) return sum + toCents(row.amount)
      return row.account?.id === account.id ? sum - toCents(row.amount) : sum
    }, toCents(start.amount)))
  return { ...base, openingBalance: sumUntil((date) => date < from), closingBalance: sumUntil(() => true) }
}

/** Sum of the accounts with a balance; `null` if none has one. */
function totalBalance(balances: readonly AccountBalance[], key: 'openingBalance' | 'closingBalance'): string | null {
  const known = balances.map((balance) => balance[key]).filter((value) => value !== null)
  return known.length === 0 ? null : fromCents(known.reduce((sum, value) => sum + toCents(value), 0n))
}

// === Validation of the creation ===

const FORM_FIELDS = ['type', 'date', 'category', 'concept', 'method', 'account', 'destinationAccount', 'party', 'reference', 'amount', 'notes', 'taxType']
const NOT_IN_TRANSFER = ['category', 'method', 'party', 'taxType']
const invalidResponse = (errors: readonly string[]) => respondWith(400, false, 'Error de validación', errors.join('; '))

function validateBody(raw: unknown, today: string, accounts: readonly MoneyAccount[]): { errors: string[] } | { request: CreateMovementRequest } {
  if (raw === null || typeof raw !== 'object' || Array.isArray(raw)) return { errors: ['body: Debe ser un objeto JSON'] }
  const body = raw as Record<string, unknown>
  const errors = new Map<string, string>()
  const addProblem = (field: string, message: string) => { if (!errors.has(field)) errors.set(field, message) }
  const transfer = body.type === 'INTERNAL_TRANSFER'
  for (const [key, value] of Object.entries(body)) {
    if (!FORM_FIELDS.includes(key)) addProblem(key, 'campo no permitido')
    else if (value !== null && typeof value !== 'string') addProblem(key, 'Debe ser texto')
    else if (value !== null && (transfer ? NOT_IN_TRANSFER.includes(key) : key === 'destinationAccount')) addProblem(key, 'No aplica a este tipo')
  }
  const textOf = (key: string) => (typeof body[key] === 'string' ? body[key] : '')
  const values = Object.fromEntries(FORM_FIELDS.map((key) => [key, textOf(key)]))
  // The schema is the form's: a transfer carries no payment method, but the field exists with a valid value.
  const parsed = movementSchema({ today }).safeParse(transfer ? { ...values, method: 'CASH' } : values)
  for (const issue of parsed.error?.issues ?? []) addProblem(String(issue.path[0] ?? 'body'), issue.message)
  for (const key of ['account', 'destinationAccount']) {
    if (textOf(key) === '') continue
    const account = accounts.find((account) => account.id === textOf(key))
    if (!account?.active) addProblem(key, account ? 'La cuenta está inactiva' : 'La cuenta no existe')
  }
  if (errors.size > 0 || !parsed.success) return { errors: [...errors].map(([field, message]) => `${field}: ${message}`) }
  return { request: toMovementRequest(parsed.data) }
}

type MovementHandlerOptions = {
  latencyMs?: number
  now?: () => Date
  user?: string
  /** Additional movements (to test the export's limit). */
  extra?: number
}

export function createMovementsHandlers({ latencyMs = MOCK_LATENCY_MS, now = () => new Date(), user = MOCK_USER, extra = 0 }: MovementHandlerOptions = {}) {
  const base = `${apiBaseUrl}/companies/:companyId/movements`
  const accountsUrl = `${apiBaseUrl}/companies/:companyId/money-accounts`
  const accountStore = async (request: Request, rawCompanyId: unknown) => {
    await delay(latencyMs)
    const companyId = companyOf(request, rawCompanyId)
    return typeof companyId === 'number' ? companyStore(companyId, todayIso(now()), extra) : companyId
  }
  /** Creation (without `id`) or edit; the name is not repeated in the company. */
  const saveAccount = (current: CompanyStore, body: unknown, id?: string) => {
    // Without a name, an initial account keeps the system's.
    const nameCode = (body as { name?: unknown }).name === null ? current.accounts.find((account) => account.id === id)?.nameCode ?? null : null
    const parsed = accountSchema.safeParse({
      ...(body as object), ...(nameCode && { name: accountLabel({ name: null, nameCode }) }), ...(id === undefined && { active: true }),
    })
    if (!parsed.success) return invalidResponse(parsed.error.issues.map((issue) => `${String(issue.path[0] ?? 'body')}: ${issue.message}`))
    if (id !== undefined && !current.accounts.some((account) => account.id === id)) return respondWith(404, false, NOT_FOUND, null)
    if (current.accounts.some((account) => account.id !== id && accountLabel(account).toLowerCase() === parsed.data.name.toLowerCase())) return maskedConflict()
    const saved: MoneyAccount = { ...parsed.data, name: nameCode ? null : parsed.data.name, nameCode, id: id ?? crypto.randomUUID() }
    current.accounts = [...current.accounts.filter((account) => account.id !== id), saved]
    return respondWith(id === undefined ? 201 : 200, true, 'Cuenta guardada', saved)
  }
  /** Validates and applies the filters of the list and of the export. */
  const filterRows = (url: URL, current: CompanyStore, errors: string[]) => {
    const search = (url.searchParams.get('search') ?? '').trim()
    if (search.length > 100) errors.push('search: No debe superar 100 caracteres')
    const type = enumParam(url, 'type', MOVEMENT_TYPES, errors)
    const origin = enumParam(url, 'origin', MOVEMENT_ORIGINS, errors)
    const method = enumParam(url, 'method', PAYMENT_METHODS, errors)
    const category = enumParam(url, 'category', MOVEMENT_CATEGORIES, errors)
    const from = dateParam(url, 'from', errors)
    const to = dateParam(url, 'to', errors)
    if (from && to && from > to) errors.push('from: Debe ser anterior o igual a to')
    const scope = current.rows.filter((row) =>
      (!type || row.type === type) && (!origin || row.origin === origin) && (!method || row.method === method)
      && (!from || row.date >= from) && (!to || row.date <= to)
      && (!search || [row.number, conceptLabel(row), row.category && categoryLabel(row.category), row.reference].some((value) => value !== null && normalizeText(value).includes(normalizeText(search)))))
    const matching = scope.filter((movement) => !category || movement.category === category)
      // From most recent to oldest; on the same day, the last one recorded first.
      .reverse().sort((left, right) => right.date.localeCompare(left.date))
    return { from, to, scope, matching }
  }
  /** Manual and not voided, or the error response. */
  const findEditable = (current: CompanyStore, id: unknown) => {
    const found = current.rows.find((row) => row.id === id)
    if (!found) return respondWith(404, false, NOT_FOUND, null)
    if (found.origin !== 'MANUAL') return invalidResponse(['movementId: Solo se puede con un movimiento manual'])
    return found.voided ? maskedConflict() : found
  }
  /** The rows are not mutated: the client's cache could share them. */
  const updateRow = (current: CompanyStore, row: MovementDetail, changes: Partial<MovementDetail>) => {
    const updated = { ...row, ...changes }
    current.rows = current.rows.map((movement) => (movement === row ? updated : movement))
    return updated
  }
  return [
    http.get(`${base}/export`, async ({ params, request }) => {
      const current = await accountStore(request, params.companyId)
      if (!('accounts' in current)) return current
      const errors: string[] = []
      const url = new URL(request.url)
      if (!url.searchParams.get('language')) errors.push('language: Es obligatorio')
      const { matching } = filterRows(url, current, errors)
      if (errors.length > 0) return invalidResponse(errors)
      if (matching.length > CSV_MAX_ROWS) return invalidResponse([tooManyRowsMessage(matching.length, 'movimientos')])
      return new HttpResponse(movementsCsv(matching), { headers: { 'Content-Type': 'text/csv;charset=UTF-8' } })
    }),
    http.post(`${base}/:id/void`, async ({ params, request }) => {
      const current = await accountStore(request, params.companyId)
      if (!('accounts' in current)) return current
      const parsed = voidSchema.strict().safeParse(await request.json())
      if (!parsed.success) return invalidResponse(parsed.error.issues.map((issue) => `${String(issue.path[0] ?? 'body')}: ${issue.message}`))
      const row = findEditable(current, params.id)
      if (!('number' in row)) return row
      if (reconciledIds.has(row.id)) return invalidResponse(['reason: Está conciliado con el banco. Deshaz antes la conciliación'])
      return respondWith(200, true, 'Movimiento anulado correctamente', updateRow(current, row, {
        voided: true, voidReason: parsed.data.reason, voidedBy: user, voidedAt: now().toISOString(),
      }))
    }),
    http.put(`${base}/:id/support`, async ({ params, request }) => {
      const current = await accountStore(request, params.companyId)
      if (!('accounts' in current)) return current
      const content = await request.arrayBuffer()
      const fileName = new URL(request.url).searchParams.get('fileName') ?? ''
      const contentType = request.headers.get('Content-Type') ?? ''
      const problem = supportProblem({ name: fileName, type: contentType, size: content.byteLength })
      if (problem) return invalidResponse([`content: ${problem}`])
      const row = findEditable(current, params.id)
      if (!('number' in row)) return row
      current.files.set(row.id, content)
      return respondWith(200, true, 'Soporte guardado correctamente', updateRow(current, row, {
        support: { fileName, contentType, size: content.byteLength, uploadedBy: user, uploadedAt: now().toISOString() },
      }))
    }),
    http.get(`${base}/:id/support`, async ({ params, request }) => {
      const current = await accountStore(request, params.companyId)
      if (!('accounts' in current)) return current
      const type = current.rows.find((row) => row.id === params.id)?.support?.contentType
      const content = current.files.get(String(params.id))
      return type && content ? new HttpResponse(content, { headers: { 'Content-Type': type } }) : respondWith(404, false, NOT_FOUND, null)
    }),
    http.get(accountsUrl, async ({ params, request }) => {
      const current = await accountStore(request, params.companyId)
      return 'accounts' in current
        ? respondWith(200, true, 'Cuentas obtenidas', sortAccounts(current.accounts))
        : current
    }),
    http.get(`${accountsUrl}/balances`, async ({ params, request }) => {
      const current = await accountStore(request, params.companyId)
      if (!('accounts' in current)) return current
      const url = new URL(request.url)
      const errors: string[] = []
      const from = dateParam(url, 'from', errors)
      const to = dateParam(url, 'to', errors)
      if (from && to && from > to) errors.push('from: Debe ser anterior o igual a to')
      if (errors.length > 0) return invalidResponse(errors)
      return respondWith(200, true, 'Saldos obtenidos', sortAccounts(current.accounts).map((account) => balanceOf(current, account, from, to)))
    }),
    http.put(`${accountsUrl}/:id/starting-balance`, async ({ params, request }) => {
      const current = await accountStore(request, params.companyId)
      if (!('accounts' in current)) return current
      const parsed = startingBalanceSchema({ today: todayIso(now()) }).strict().safeParse(await request.json())
      if (!parsed.success) return invalidResponse(parsed.error.issues.map((issue) => `${String(issue.path[0] ?? 'body')}: ${issue.message}`))
      const account = current.accounts.find((account) => account.id === params.id)
      if (!account) return respondWith(404, false, NOT_FOUND, null)
      current.starting.set(account.id, parsed.data)
      return respondWith(200, true, 'Saldo de partida guardado', balanceOf(current, account))
    }),
    http.post(accountsUrl, async ({ params, request }) => {
      const current = await accountStore(request, params.companyId)
      return 'accounts' in current ? saveAccount(current, await request.json()) : current
    }),
    http.put(`${accountsUrl}/:id`, async ({ params, request }) => {
      const current = await accountStore(request, params.companyId)
      return 'accounts' in current ? saveAccount(current, await request.json(), String(params.id)) : current
    }),
    http.get(base, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const url = new URL(request.url)
      const errors: string[] = []
      const current = companyStore(companyId, todayIso(now()), extra)
      const { from, to, scope, matching } = filterRows(url, current, errors)
      const page = queryInt(url, 'page', 0, 10_000, 0, errors)
      const size = queryInt(url, 'size', 1, 100, 20, errors)
      if (errors.length > 0) return invalidResponse(errors)

      const balances = current.accounts.map((account) => balanceOf(current, account, from, to))
      return respondWith(200, true, 'Movimientos obtenidos', {
        items: matching.slice(page * size, (page + 1) * size).map(toRow),
        page, size, totalElements: matching.length, totalPages: Math.ceil(matching.length / size),
        summary: {
          ...summaryOf(matching, scope),
          openingBalance: totalBalance(balances, 'openingBalance'), closingBalance: totalBalance(balances, 'closingBalance'),
        },
      })
    }),
    http.get(`${base}/:id`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const found = companyStore(companyId, todayIso(now()), extra).rows.find((row) => row.id === params.id)
      return found ? respondWith(200, true, 'Movimiento obtenido', found) : respondWith(404, false, NOT_FOUND, null)
    }),
    http.post(base, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const key = request.headers.get('Idempotency-Key')
      if (!key || !UUID.test(key)) return invalidResponse(['Idempotency-Key: Es obligatorio y debe ser un UUID'])
      const body: unknown = await request.json().catch(() => null)
      // From here on there is no `await`: two requests with the same key cannot interleave.
      const today = todayIso(now())
      const current = companyStore(companyId, today, extra)
      const repeated = current.idempotency.get(key)
      if (repeated) return respondWith(201, true, 'Movimiento registrado correctamente', repeated)
      const result = validateBody(body, today, current.accounts)
      if ('errors' in result) return invalidResponse(result.errors)
      const refOf = (id: string) => current.accounts.filter((account) => account.id === id).map(({ name, nameCode }) => ({ id, name, nameCode })).at(0)
      const created: MovementDetail = {
        category: null, conceptCode: null, sourceNumber: null, method: null, party: null, taxType: null, ...result.request,
        account: refOf(result.request.account) ?? null,
        destinationAccount: result.request.type === 'INTERNAL_TRANSFER' ? refOf(result.request.destinationAccount) ?? null : null,
        id: crypto.randomUUID(), number: manualNumber(current.nextManual), origin: 'MANUAL', sourceId: null,
        createdBy: user, createdAt: now().toISOString(), ...FRESH,
      }
      current.nextManual += 1
      current.rows.push(created)
      current.idempotency.set(key, created)
      return respondWith(201, true, 'Movimiento registrado correctamente', created)
    }),
  ]
}
