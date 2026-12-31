import { delay, http, HttpResponse } from 'msw'
import { methodLabel } from '@/features/movements/model/format'
import { categoryLabel, conceptLabel } from '@/features/movements/model/labels'
import {
  accountSchema, movementSchema, startingBalanceSchema, supportProblem, toMovementRequest, voidSchema,
} from '@/features/movements/model/schemas'
import {
  MOVEMENT_CATEGORIES, MOVEMENT_ORIGINS, MOVEMENT_TYPES, ORIGIN_LABELS, PAYMENT_METHODS, TYPE_LABELS, type CreateMovementRequest,
  type MovementDetail, type MovementRow, type MovementsSummary,
} from '@/features/movements/model/types'
import type { AccountBalance, MoneyAccount, StartingBalance } from '@/features/money-accounts/model/types'
import { apiBaseUrl } from '@/shared/config/env'
import { translator } from '@/shared/i18n'
import { addDays, todayIso } from '@/shared/lib/businessDate'
import { csvAmount, csvContent, CSV_MAX_ROWS, escapeCsv, tooManyRowsMessage } from '@/shared/lib/csv'
import { addMoney, fromCents, subtractMoney, toCents } from '@/shared/lib/decimal'
import { companyOf, maskedConflict, dateParam, enumParam, fold, MOCK_LATENCY_MS, NOT_FOUND, queryInt, respond } from './support'

/**
 * Simulated income and expenses backend (the backend's docs/movement-api.md): for the tests (MSW in Node) and, with VITE_MOCK_MOVEMENTS, in the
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
  GENERAL_CASH: { name: 'Caja general', type: 'CASH' }, PETTY_CASH: { name: 'Caja chica', type: 'CASH' },
  BANCO_POPULAR: { name: 'Banco Popular', type: 'BANK' }, BANRESERVAS: { name: 'Banreservas', type: 'BANK' },
  CARDS_RECEIVABLE: { name: 'Tarjetas por liquidar', type: 'CARD' },
} as const satisfies Record<string, Pick<MoneyAccount, 'name' | 'type'>>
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
const pad = (n: number, width: number) => String(n).padStart(width, '0')
/** Id of the mock's movement `index` (0 = the most recent) and of the source document (for the tests). */
export const movementIdOf = (companyId: number, index: number) => `00000000-0000-4000-d000-${pad(companyId, 4)}${pad(index, 8)}`
export const sourceIdOf = (companyId: number, index: number) => `00000000-0000-4000-d500-${pad(companyId, 4)}${pad(index, 8)}`
/** What a freshly recorded movement has: neither voided nor with a supporting document. */
const FRESH = { voided: false, voidReason: null, voidedBy: null, voidedAt: null, support: null } as const
const manualNumber = (n: number) => `MOV-${pad(n, 6)}`

function seed(companyId: number, today: string, extra: number): CompanyStore {
  const accountRef = (account?: MockAccount) => (account ? { id: accountIdOf(companyId, account), name: ACCOUNT_SEED[account].name } : null)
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
      number: row.origin === 'MANUAL' ? manualNumber(current.nextManual) : `${PREFIX[row.origin]}${pad(MOVEMENTS_SEED + extra - index, 5)}`,
      date, concept: row.concept, conceptCode: row.conceptCode ?? null, sourceNumber: row.sourceNumber ?? null, category: row.category, type: row.type, origin: row.origin, method: row.method,
      amount: fromCents(toCents(row.amount) + BigInt(cycle % 10) * 12_575n),
      account: accountRef(row.account), destinationAccount: accountRef(row.destinationAccount), party: row.party ?? null,
      reference: row.reference ?? null, notes: row.notes ?? null, sourceId: manual ? null : sourceIdOf(companyId, index),
      createdBy: MOCK_USER, createdAt: `${date}T${index % 2 === 0 ? '15' : '14'}:00:00.000Z`, ...FRESH,
    })
    if (manual) current.nextManual += 1
  }
  return current
}

function companyStore(companyId: number, today: string, extra: number): CompanyStore {
  let current = store.get(companyId)
  if (!current) {
    current = seed(companyId, today, extra)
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
  rows.map((m) => [
    escapeCsv(m.number), escapeCsv(m.date), escapeCsv(conceptLabel(m)), escapeCsv(m.category && categoryLabel(m.category)), escapeCsv(TYPE_LABELS[m.type]),
    escapeCsv(ORIGIN_LABELS[m.origin]), escapeCsv(methodLabel(m)), csvAmount(m.amount), escapeCsv(m.account?.name),
    escapeCsv(m.destinationAccount?.name), escapeCsv(t(m.voided ? 'voided' : 'csvActive')),
  ]))

const unique = <T extends string>(values: readonly (T | null)[]) => [...new Set(values.filter((v) => v !== null))]

/** `rows`, those of the filter; `scope`, the same ones without applying `category` (its options). Neither transfers nor voided ones add up. */
export function summaryOf(all: readonly MovementRow[], scope: readonly MovementRow[] = all): MovementsSummary {
  const rows = all.filter((r) => !r.voided)
  const total = (type: MovementRow['type'], from: readonly MovementRow[] = rows) =>
    addMoney(...from.filter((r) => r.type === type).map((r) => r.amount))
  const flows = rows.filter((r) => r.type !== 'INTERNAL_TRANSFER')
  const expenses = rows.filter((r) => r.type === 'EXPENSE')
  const income = total('INCOME')
  const expense = total('EXPENSE')
  return {
    income, expense, net: subtractMoney(income, expense), openingBalance: null, closingBalance: null,
    byDay: unique(flows.map((r) => r.date)).sort().map((day) => {
      const ofDay = flows.filter((r) => r.date === day)
      return { day, income: total('INCOME', ofDay), expense: total('EXPENSE', ofDay) }
    }),
    expensesByCategory: unique(expenses.map((r) => r.category))
      .map((category) => ({ category, total: total('EXPENSE', expenses.filter((r) => r.category === category)) }))
      .sort((a, b) => Number(toCents(b.total) - toCents(a.total)) || a.category.localeCompare(b.category)),
    categories: unique(scope.map((r) => r.category)).sort(),
  }
}

const sorted = (accounts: readonly MoneyAccount[]) => [...accounts].sort((a, b) => a.name.localeCompare(b.name, 'es'))

/** Opening balance plus the movements from that day on, like `MoneyAccountService`. */
function balanceOf({ starting, rows }: CompanyStore, account: MoneyAccount, from = '', to = '9999-12-31'): AccountBalance {
  const start = starting.get(account.id)
  const base = { ...account, startingBalance: start?.amount ?? null, startingDate: start?.date ?? null }
  if (!start || start.date > to) return { ...base, openingBalance: null, closingBalance: null }
  const until = (keep: (date: string) => boolean) => fromCents(rows
    .filter((r) => !r.voided && r.date >= start.date && r.date <= to && keep(r.date))
    .reduce((sum, r) => {
      if (r.destinationAccount?.id === account.id || (r.account?.id === account.id && r.type === 'INCOME')) return sum + toCents(r.amount)
      return r.account?.id === account.id ? sum - toCents(r.amount) : sum
    }, toCents(start.amount)))
  return { ...base, openingBalance: until((date) => date < from), closingBalance: until(() => true) }
}

/** Sum of the accounts with a balance; `null` if none has one. */
function totalBalance(balances: readonly AccountBalance[], key: 'openingBalance' | 'closingBalance'): string | null {
  const known = balances.map((b) => b[key]).filter((v) => v !== null)
  return known.length === 0 ? null : fromCents(known.reduce((sum, v) => sum + toCents(v), 0n))
}

// === Validation of the creation ===

const FORM_FIELDS = ['type', 'date', 'category', 'concept', 'method', 'account', 'destinationAccount', 'party', 'reference', 'amount', 'notes']
const NOT_IN_TRANSFER = ['category', 'method', 'party']
const invalid = (errors: readonly string[]) => respond(400, false, 'Error de validación', errors.join('; '))

function validate(raw: unknown, today: string, accounts: readonly MoneyAccount[]): { errors: string[] } | { request: CreateMovementRequest } {
  if (raw === null || typeof raw !== 'object' || Array.isArray(raw)) return { errors: ['body: Debe ser un objeto JSON'] }
  const body = raw as Record<string, unknown>
  const errors = new Map<string, string>()
  const add = (field: string, message: string) => { if (!errors.has(field)) errors.set(field, message) }
  const transfer = body.type === 'INTERNAL_TRANSFER'
  for (const [key, value] of Object.entries(body)) {
    if (!FORM_FIELDS.includes(key)) add(key, 'campo no permitido')
    else if (value !== null && typeof value !== 'string') add(key, 'Debe ser texto')
    else if (value !== null && (transfer ? NOT_IN_TRANSFER.includes(key) : key === 'destinationAccount')) add(key, 'No aplica a este tipo')
  }
  const text = (key: string) => (typeof body[key] === 'string' ? body[key] : '')
  const values = Object.fromEntries(FORM_FIELDS.map((key) => [key, text(key)]))
  // The schema is the form's: a transfer carries no payment method, but the field exists with a valid value.
  const parsed = movementSchema({ today }).safeParse(transfer ? { ...values, method: 'CASH' } : values)
  for (const issue of parsed.error?.issues ?? []) add(String(issue.path[0] ?? 'body'), issue.message)
  for (const key of ['account', 'destinationAccount']) {
    if (text(key) === '') continue
    const account = accounts.find((a) => a.id === text(key))
    if (!account?.active) add(key, account ? 'La cuenta está inactiva' : 'La cuenta no existe')
  }
  if (errors.size > 0 || !parsed.success) return { errors: [...errors].map(([field, message]) => `${field}: ${message}`) }
  return { request: toMovementRequest(parsed.data) }
}

type Options = {
  latencyMs?: number
  now?: () => Date
  user?: string
  /** Additional movements (to test the export's limit). */
  extra?: number
}

export function createMovementsHandlers({ latencyMs = MOCK_LATENCY_MS, now = () => new Date(), user = MOCK_USER, extra = 0 }: Options = {}) {
  const base = `${apiBaseUrl}/companies/:companyId/movements`
  const accountsUrl = `${apiBaseUrl}/companies/:companyId/money-accounts`
  const accountStore = async (request: Request, rawCompanyId: unknown) => {
    await delay(latencyMs)
    const companyId = companyOf(request, rawCompanyId)
    return typeof companyId === 'number' ? companyStore(companyId, todayIso(now()), extra) : companyId
  }
  /** Creation (without `id`) or edit; the name is not repeated in the company. */
  const saveAccount = (current: CompanyStore, body: unknown, id?: string) => {
    const parsed = accountSchema.safeParse(id === undefined ? { ...(body as object), active: true } : body)
    if (!parsed.success) return invalid(parsed.error.issues.map((i) => `${String(i.path[0] ?? 'body')}: ${i.message}`))
    if (id !== undefined && !current.accounts.some((a) => a.id === id)) return respond(404, false, NOT_FOUND, null)
    if (current.accounts.some((a) => a.id !== id && a.name.toLowerCase() === parsed.data.name.toLowerCase())) return maskedConflict()
    const saved: MoneyAccount = { ...parsed.data, id: id ?? crypto.randomUUID() }
    current.accounts = [...current.accounts.filter((a) => a.id !== id), saved]
    return respond(id === undefined ? 201 : 200, true, 'Cuenta guardada', saved)
  }
  /** Validates and applies the filters of the list and of the export. */
  const filtered = (url: URL, current: CompanyStore, errors: string[]) => {
    const search = (url.searchParams.get('search') ?? '').trim()
    if (search.length > 100) errors.push('search: No debe superar 100 caracteres')
    const type = enumParam(url, 'type', MOVEMENT_TYPES, errors)
    const origin = enumParam(url, 'origin', MOVEMENT_ORIGINS, errors)
    const method = enumParam(url, 'method', PAYMENT_METHODS, errors)
    const category = enumParam(url, 'category', MOVEMENT_CATEGORIES, errors)
    const from = dateParam(url, 'from', errors)
    const to = dateParam(url, 'to', errors)
    if (from && to && from > to) errors.push('from: Debe ser anterior o igual a to')
    const scope = current.rows.filter((r) =>
      (!type || r.type === type) && (!origin || r.origin === origin) && (!method || r.method === method)
      && (!from || r.date >= from) && (!to || r.date <= to)
      && (!search || [r.number, conceptLabel(r), r.category && categoryLabel(r.category), r.reference].some((v) => v !== null && fold(v).includes(fold(search)))))
    const matching = scope.filter((r) => !category || r.category === category)
      // From most recent to oldest; on the same day, the last one recorded first.
      .reverse().sort((a, b) => b.date.localeCompare(a.date))
    return { from, to, scope, matching }
  }
  /** Manual and not voided, or the error response. */
  const editable = (current: CompanyStore, id: unknown) => {
    const found = current.rows.find((r) => r.id === id)
    if (!found) return respond(404, false, NOT_FOUND, null)
    if (found.origin !== 'MANUAL') return invalid(['movementId: Solo se puede con un movimiento manual'])
    return found.voided ? maskedConflict() : found
  }
  /** The rows are not mutated: the client's cache could share them. */
  const update = (current: CompanyStore, row: MovementDetail, changes: Partial<MovementDetail>) => {
    const updated = { ...row, ...changes }
    current.rows = current.rows.map((r) => (r === row ? updated : r))
    return updated
  }
  return [
    http.get(`${base}/export`, async ({ params, request }) => {
      const current = await accountStore(request, params.companyId)
      if (!('accounts' in current)) return current
      const errors: string[] = []
      const url = new URL(request.url)
      if (!url.searchParams.get('language')) errors.push('language: Es obligatorio')
      const { matching } = filtered(url, current, errors)
      if (errors.length > 0) return invalid(errors)
      if (matching.length > CSV_MAX_ROWS) return invalid([tooManyRowsMessage(matching.length, 'movimientos')])
      return new HttpResponse(movementsCsv(matching), { headers: { 'Content-Type': 'text/csv;charset=UTF-8' } })
    }),
    http.post(`${base}/:id/void`, async ({ params, request }) => {
      const current = await accountStore(request, params.companyId)
      if (!('accounts' in current)) return current
      const parsed = voidSchema.strict().safeParse(await request.json())
      if (!parsed.success) return invalid(parsed.error.issues.map((i) => `${String(i.path[0] ?? 'body')}: ${i.message}`))
      const row = editable(current, params.id)
      if (!('number' in row)) return row
      if (reconciledIds.has(row.id)) return invalid(['reason: Está conciliado con el banco. Deshaz antes la conciliación'])
      return respond(200, true, 'Movimiento anulado correctamente', update(current, row, {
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
      if (problem) return invalid([`content: ${problem}`])
      const row = editable(current, params.id)
      if (!('number' in row)) return row
      current.files.set(row.id, content)
      return respond(200, true, 'Soporte guardado correctamente', update(current, row, {
        support: { fileName, contentType, size: content.byteLength, uploadedBy: user, uploadedAt: now().toISOString() },
      }))
    }),
    http.get(`${base}/:id/support`, async ({ params, request }) => {
      const current = await accountStore(request, params.companyId)
      if (!('accounts' in current)) return current
      const type = current.rows.find((r) => r.id === params.id)?.support?.contentType
      const content = current.files.get(String(params.id))
      return type && content ? new HttpResponse(content, { headers: { 'Content-Type': type } }) : respond(404, false, NOT_FOUND, null)
    }),
    http.get(accountsUrl, async ({ params, request }) => {
      const current = await accountStore(request, params.companyId)
      return 'accounts' in current
        ? respond(200, true, 'Cuentas obtenidas', sorted(current.accounts))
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
      if (errors.length > 0) return invalid(errors)
      return respond(200, true, 'Saldos obtenidos', sorted(current.accounts).map((a) => balanceOf(current, a, from, to)))
    }),
    http.put(`${accountsUrl}/:id/starting-balance`, async ({ params, request }) => {
      const current = await accountStore(request, params.companyId)
      if (!('accounts' in current)) return current
      const parsed = startingBalanceSchema({ today: todayIso(now()) }).strict().safeParse(await request.json())
      if (!parsed.success) return invalid(parsed.error.issues.map((i) => `${String(i.path[0] ?? 'body')}: ${i.message}`))
      const account = current.accounts.find((a) => a.id === params.id)
      if (!account) return respond(404, false, NOT_FOUND, null)
      current.starting.set(account.id, parsed.data)
      return respond(200, true, 'Saldo de partida guardado', balanceOf(current, account))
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
      const { from, to, scope, matching } = filtered(url, current, errors)
      const page = queryInt(url, 'page', 0, 10_000, 0, errors)
      const size = queryInt(url, 'size', 1, 100, 20, errors)
      if (errors.length > 0) return invalid(errors)

      const balances = current.accounts.map((a) => balanceOf(current, a, from, to))
      return respond(200, true, 'Movimientos obtenidos', {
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
      const found = companyStore(companyId, todayIso(now()), extra).rows.find((r) => r.id === params.id)
      return found ? respond(200, true, 'Movimiento obtenido', found) : respond(404, false, NOT_FOUND, null)
    }),
    http.post(base, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const key = request.headers.get('Idempotency-Key')
      if (!key || !UUID.test(key)) return invalid(['Idempotency-Key: Es obligatorio y debe ser un UUID'])
      const body: unknown = await request.json().catch(() => null)
      // From here on there is no `await`: two requests with the same key cannot interleave.
      const today = todayIso(now())
      const current = companyStore(companyId, today, extra)
      const repeated = current.idempotency.get(key)
      if (repeated) return respond(201, true, 'Movimiento registrado correctamente', repeated)
      const result = validate(body, today, current.accounts)
      if ('errors' in result) return invalid(result.errors)
      const refOf = (id: string) => current.accounts.filter((a) => a.id === id).map(({ name }) => ({ id, name })).at(0)
      const created: MovementDetail = {
        category: null, conceptCode: null, sourceNumber: null, method: null, party: null, ...result.request,
        account: refOf(result.request.account) ?? null,
        destinationAccount: result.request.type === 'INTERNAL_TRANSFER' ? refOf(result.request.destinationAccount) ?? null : null,
        id: crypto.randomUUID(), number: manualNumber(current.nextManual), origin: 'MANUAL', sourceId: null,
        createdBy: user, createdAt: now().toISOString(), ...FRESH,
      }
      current.nextManual += 1
      current.rows.push(created)
      current.idempotency.set(key, created)
      return respond(201, true, 'Movimiento registrado correctamente', created)
    }),
  ]
}
