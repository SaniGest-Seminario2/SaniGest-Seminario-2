import { z } from 'zod'
import { INCOME_TYPES, type IncomeType } from '@/features/invoices/model/types'
import { moneyField } from '@/shared/forms/decimalFields'
import { translator } from '@/shared/i18n'
import { divideHalfUp, fromCents, percentOf, signedCents, toCents } from '@/shared/lib/decimal'
import { addMonths } from './monthClosing'
import type { PaymentForms } from './salesTaxReports'

const t = translator('reports')
const common = translator('common')

/**
 * Draft of the IT-1 (the backend's docs/tax-report-it1.md): the servers give the sums and the boxes are calculated here,
 * following the DGII's instructions. The box numbers are those of the 2020 form, and their names always go in Spanish: they have
 * to be found in the Oficina Virtual.
 */

type Counted = { count: number; amount: string }
type Split = { goods: string; services: string }

/** Bases without taxes, minus the credit notes of up to 30 days: they can be negative. */
export type SalesIt1 = {
  month: string
  fiscalCredit: Counted
  consumer: Counted
  specialRegime: Counted
  government: Counted
  /** All of the month's. */
  creditNotes: Counted
  /** Those of more than 30 days. */
  lateCreditNotes: Counted
  /** Sales with taxes, without subtracting notes. */
  paymentForms: PaymentForms
  income: { incomeType: IncomeType; amount: string }[]
  /** Without `assetSales`. */
  taxed18: string
  taxed16: string
  assetSales: string
  exempt: string
  /** What is taxed and was sold without ITBIS to a special regime; it is not in `exempt`. */
  exemptByDestination: string
  mostlyServices: boolean
  /** The invoiced one, minus that of the notes. */
  itbis: string
  /** By the customers. */
  itbisWithheld: string
  drafts: number
  /** `null` if it has not been saved. */
  draft: It1Draft | null
  /** Credit balance of the previous month's draft; `null` if there is none. */
  carriedCredit: string | null
}

export type PurchasesIt1 = {
  month: string
  toCost: Split
  /** Without `proportional`. */
  deductible: Split
  proportional: Split
  /** ITBIS of what does not go in the 606 file. */
  leftOut: string
  drafts: number
  /** ITBIS withheld from suppliers, per box. */
  withheld: {
    individuals: string; companiesFull: string; companiesPartial: string; simplified18: string; simplified16: string
    informal18: string; informal16: string
  }
}

const ENTRY_AMOUNTS = [
  'importItbis', 'importItbisProportional', 'adjustmentAmount', 'cardWithheld', 'stateWithheld', 'compensable', 'previousCredit',
  'paymentsOnAccount', 'compensations', 'withholdingPaymentsOnAccount',
] as const
type EntryAmount = (typeof ENTRY_AMOUNTS)[number]

/** What does not come out of the registered documents and the company types. */
export type It1Entries = Record<EntryAmount, string> & { adjustmentCount: number }
export type It1Draft = It1Entries & { newCredit: string; savedAt: string }
export type It1FormValues = Record<EntryAmount, string> & { adjustmentCount: string }
export const IT1_FIELDS = [...ENTRY_AMOUNTS, 'adjustmentCount'] as const

const NO_AMOUNTS = Object.fromEntries(ENTRY_AMOUNTS.map((name) => [name, '0.00'])) as Record<EntryAmount, string>

/** What was saved; if there is nothing, only the balance the previous month left. */
export const entriesFormValues = ({ draft, carriedCredit }: SalesIt1): It1FormValues => (draft
  ? { ...Object.fromEntries(ENTRY_AMOUNTS.map((name) => [name, draft[name]])) as Record<EntryAmount, string>, adjustmentCount: String(draft.adjustmentCount) }
  : { ...NO_AMOUNTS, previousCredit: carriedCredit ?? '0.00', adjustmentCount: '0' })
export const entriesOf = (values: It1FormValues): It1Entries => ({ ...values, adjustmentCount: Number(values.adjustmentCount) || 0 })

export const ADJUSTMENT_BOTH = t('adjustmentBoth')
export const STATE_EXCEEDS = t('stateExceeds')

export function it1Schema(itbisWithheld: string) {
  const amounts = Object.fromEntries(ENTRY_AMOUNTS.map((name) => [name, moneyField()])) as Record<EntryAmount, ReturnType<typeof moneyField>>
  return z.object({ ...amounts, adjustmentCount: z.string().trim().regex(/^\d{1,6}$/, common('wholeNumber')) }).superRefine((v, ctx) => {
    if ((Number(v.adjustmentCount) > 0) !== (toCents(v.adjustmentAmount) > 0n)) {
      ctx.addIssue({ code: 'custom', path: ['adjustmentCount'], message: ADJUSTMENT_BOTH })
    }
    if (toCents(v.stateWithheld) > signedCents(itbisWithheld)) ctx.addIssue({ code: 'custom', path: ['stateWithheld'], message: STATE_EXCEEDS })
  })
}

/** The IT-1 is due on the 20th of the following month. */
export const it1DueDate = (month: string): string => `${addMonths(month, 1)}-20`

/** A box: `amount`, or the four columns of "ITBIS pagado". `total` highlights the ones the Oficina Virtual adds up. */
export type Box = { box: number; label: string; count?: number; amount: string; total?: boolean }
export type PaidBox = { box: number; label: string; columns: readonly [string, string, string, string]; total?: boolean }
export const PAID_COLUMNS = ['Compras locales', 'Servicios', 'Importaciones', 'Total']
export const COEFFICIENT_LABEL = 'Coeficiente de proporcionalidad'
export type Section<T = Box> = { title: string; boxes: T[] }

export type It1 = {
  annex: Section[]
  paid: Section<PaidBox>
  /** With two decimals, in %. */
  coefficient: string
  form: Section[]
  charged: string
  deductible: string
  /** Boxes 33 and 34: one of the two is zero. */
  due: string
  newCredit: string
  withheld: string
  total: string
  /** Some box comes out negative and the Oficina Virtual does not accept it. */
  negative: boolean
}

const INCOME_BOXES: Readonly<Record<IncomeType, string>> = {
  OPERATIONS: 'Ingresos por operaciones (no financieros)', FINANCIAL: 'Ingresos financieros', EXTRAORDINARY: 'Ingresos extraordinarios',
  RENTAL: 'Ingresos por arrendamientos', ASSET_SALE: 'Ingresos por ventas de activos depreciables', OTHER: 'Otros ingresos',
}

const positive = (cents: bigint) => (cents > 0n ? cents : 0n)
const sum = (values: readonly bigint[]) => values.reduce((a, b) => a + b, 0n)
/** The base whose ITBIS at that rate is the given one: that way the calculated box matches what was withheld. */
const baseOf = (itbis: string, rate: bigint) => divideHalfUp(toCents(itbis) * 100n, rate)

type Columns = readonly [goods: bigint, services: bigint, imports: bigint]
const addColumns = (a: Columns, b: Columns): Columns => [a[0] + b[0], a[1] + b[1], a[2] + b[2]]
const NO_COLUMNS: Columns = [0n, 0n, 0n]
const splitCents = ({ goods, services }: Split, imports = 0n): Columns => [signedCents(goods), signedCents(services), imports]

export function calculateIt1(sales: SalesIt1, purchases: PurchasesIt1, e: It1Entries): It1 {
  const m = fromCents
  const row = (box: number, label: string, cents: bigint, rest: Partial<Box> = {}): Box => ({ box, label, amount: m(cents), ...rest })
  const paidRow = (box: number, label: string, c: Columns, total = false): PaidBox => (
    { box, label, columns: [m(c[0]), m(c[1]), m(c[2]), m(sum(c))], total })

  // Annex A, II and IT-1, II. What is withdrawn or missing is taxed at 18 %, and the notes of more than 30 days are added back.
  const adjustment = toCents(e.adjustmentAmount)
  const late = signedCents(sales.lateCreditNotes.amount)
  const operations = signedCents(sales.fiscalCredit.amount) + signedCents(sales.consumer.amount)
    + signedCents(sales.specialRegime.amount) + signedCents(sales.government.amount) - signedCents(sales.creditNotes.amount) + adjustment + late
  const exempt = signedCents(sales.exempt)
  const byDestination = signedCents(sales.exemptByDestination)
  const taxed = operations - exempt - byDestination
  // What is exempt by destination counts as taxed in the proportionality.
  const withCredit = taxed + byDestination
  const taxed18 = signedCents(sales.taxed18) + adjustment
  const taxed16 = signedCents(sales.taxed16)
  const assets = signedCents(sales.assetSales)

  const forms = (['cash', 'transfer', 'card', 'credit'] as const).map((f) => signedCents(sales.paymentForms[f]))
  const incomeOf = (type: IncomeType) => signedCents(sales.income.find((i) => i.incomeType === type)?.amount ?? '0.00')
    + (type === 'OPERATIONS' ? adjustment : 0n)

  // V. What was withheld from the company.
  const withheldByCustomers = signedCents(sales.itbisWithheld)
  const byState = toCents(e.stateWithheld) > withheldByCustomers ? positive(withheldByCustomers) : toCents(e.stateWithheld)
  const byOthers = withheldByCustomers - byState
  const byCards = toCents(e.cardWithheld)
  const computable = byCards + byOthers + byState

  // IX. ITBIS paid. A company that sells taxed goods and services uses the box of what it sells the most.
  const toCost = splitCents(purchases.toCost)
  const deductible = splitCents(purchases.deductible, toCents(e.importItbis))
  const [forGoods, forServices] = sales.mostlyServices ? [NO_COLUMNS, deductible] : [deductible, NO_COLUMNS]
  const proportional = splitCents(purchases.proportional, toCents(e.importItbisProportional))
  const share = (cents: bigint) => (operations > 0n && withCredit > 0n ? divideHalfUp(cents * withCredit, operations) : 0n)
  const admitted: Columns = [share(proportional[0]), share(proportional[1]), share(proportional[2])]
  const paid = addColumns(deductible, admitted)
  const coefficient = m(share(10_000n))

  // III. Settlement.
  const charged = [percentOf(taxed18, '18'), percentOf(taxed16, '16'), percentOf(assets, '18')]
  const totalCharged = sum(charged)
  const totalPaid = sum(paid)
  const [compensable, previous, onAccount, compensations] = [e.compensable, e.previousCredit, e.paymentsOnAccount, e.compensations].map(toCents)
  const net = totalCharged - totalPaid - compensable - previous - computable - onAccount - compensations

  // A. Withheld from suppliers.
  const w = purchases.withheld
  const base = {
    individuals: baseOf(w.individuals, 18n), full: baseOf(w.companiesFull, 18n), partial: divideHalfUp(toCents(w.companiesPartial) * 1000n, 54n),
    simplified18: baseOf(w.simplified18, 18n), simplified16: baseOf(w.simplified16, 16n),
    informal18: baseOf(w.informal18, 18n), informal16: baseOf(w.informal16, 16n),
  }
  const c = Object.fromEntries(Object.entries(w).map(([key, value]) => [key, toCents(value)])) as Record<keyof typeof w, bigint>
  const withheld = sum(Object.values(c))
  const withholdingNet = withheld - toCents(e.withholdingPaymentsOnAccount)
  const due = positive(net)

  return {
    annex: [
      {
        title: 'II. Operaciones por tipo de comprobante, sin impuestos',
        boxes: [
          row(1, 'Comprobantes válidos para crédito fiscal (01 y 31)', signedCents(sales.fiscalCredit.amount), { count: sales.fiscalCredit.count }),
          row(2, 'Comprobantes de consumo (02 y 32)', signedCents(sales.consumer.amount), { count: sales.consumer.count }),
          row(4, 'Notas de crédito (04 y 34)', signedCents(sales.creditNotes.amount), { count: sales.creditNotes.count }),
          row(6, 'Comprobantes de regímenes especiales (14 y 44)', signedCents(sales.specialRegime.amount), { count: sales.specialRegime.count }),
          row(7, 'Comprobantes gubernamentales (15 y 45)', signedCents(sales.government.amount), { count: sales.government.count }),
          row(9, 'Otras operaciones (positivas)', adjustment + late, { count: e.adjustmentCount + sales.lateCreditNotes.count }),
          row(11, 'Total de operaciones', operations, { total: true }),
        ],
      },
      {
        title: 'III. Operaciones por tipo de venta, con impuestos',
        boxes: [
          row(12, 'Efectivo', forms[0]), row(13, 'Cheque o transferencia', forms[1]), row(14, 'Tarjeta débito/crédito', forms[2]),
          row(15, 'A crédito', forms[3]), row(19, 'Total por tipo de venta', sum(forms), { total: true }),
        ],
      },
      {
        title: 'IV. Operaciones por tipo de ingreso, sin impuestos',
        boxes: [
          ...INCOME_TYPES.map((type, i) => row(20 + i, INCOME_BOXES[type], incomeOf(type))),
          row(26, 'Total por tipo de ingreso', sum(INCOME_TYPES.map(incomeOf)), { total: true }),
        ],
      },
      {
        title: 'V. Pagos computables por retenciones',
        boxes: [
          row(27, 'Retenciones de las tarjetas (Norma 08-04)', byCards), row(29, 'Otras retenciones (Norma 02-05)', byOthers),
          row(31, 'Retenciones de entidades del Estado', byState), row(33, 'Total de pagos computables', computable, { total: true }),
        ],
      },
      { title: 'VIII. Datos informativos', boxes: [row(43, 'Notas de crédito emitidas a más de 30 días de la factura', late)] },
    ],
    paid: {
      title: 'IX. ITBIS pagado',
      boxes: [
        paidRow(47, 'Otros ITBIS pagados no deducibles', toCost), paidRow(48, 'Total ITBIS no deducible', toCost, true),
        paidRow(50, 'En la producción o venta de bienes gravados', forGoods), paidRow(51, 'En la prestación de servicios gravados', forServices),
        paidRow(52, 'Total ITBIS deducible no sujeto a proporcionalidad', deductible, true),
        paidRow(53, 'ITBIS sujeto a proporcionalidad', proportional), paidRow(55, 'ITBIS admitido por proporcionalidad', admitted),
        paidRow(56, 'Total ITBIS deducible', paid, true),
      ],
    },
    coefficient,
    form: [
      {
        title: 'II. Ingresos por operaciones',
        boxes: [
          row(1, 'Total de operaciones del período', operations), row(4, 'Ventas locales de bienes o servicios exentos', exempt),
          row(5, 'Ventas de bienes o servicios exentos por destino', byDestination),
          row(9, 'Total de ingresos por operaciones no gravadas', exempt + byDestination, { total: true }),
          row(10, 'Total de ingresos por operaciones gravadas', taxed, { total: true }),
          row(11, 'Operaciones gravadas al 18 %', taxed18), row(12, 'Operaciones gravadas al 16 %', taxed16),
          row(15, 'Ventas de activos depreciables', assets),
        ],
      },
      {
        title: 'III. Liquidación',
        boxes: [
          row(16, 'ITBIS cobrado (18 % de la casilla 11)', charged[0]), row(17, 'ITBIS cobrado (16 % de la casilla 12)', charged[1]),
          row(20, 'ITBIS cobrado por activos depreciables (18 % de la casilla 15)', charged[2]),
          row(21, 'Total ITBIS cobrado', totalCharged, { total: true }),
          row(22, 'ITBIS pagado en compras locales', paid[0]), row(23, 'ITBIS pagado por servicios deducibles', paid[1]),
          row(24, 'ITBIS pagado en importaciones', paid[2]), row(25, 'Total ITBIS deducible', totalPaid, { total: true }),
          row(26, 'Impuesto a pagar', positive(totalCharged - totalPaid)), row(27, 'Saldo a favor', positive(totalPaid - totalCharged)),
          row(28, 'Saldos compensables autorizados', compensable), row(29, 'Saldo a favor anterior', previous),
          row(30, 'Pagos computables por retenciones', computable), row(31, 'Otros pagos computables a cuenta', onAccount),
          row(32, 'Compensaciones o reembolsos autorizados', compensations),
          row(33, 'Diferencia a pagar', due, { total: true }), row(34, 'Nuevo saldo a favor', positive(-net), { total: true }),
          row(38, 'Total a pagar', due, { total: true }),
        ],
      },
      {
        title: 'A. ITBIS retenido a proveedores',
        boxes: [
          row(39, 'Servicios de personas físicas', base.individuals), row(41, 'Total de personas físicas y entidades no lucrativas', base.individuals, { total: true }),
          row(42, 'Servicios de sociedades (Norma 07-09)', base.full), row(43, 'Servicios de sociedades (Normas 02-05 y 07-07)', base.partial),
          row(44, 'Contribuyentes acogidos al RST, al 18 %', base.simplified18), row(45, 'Contribuyentes acogidos al RST, al 16 %', base.simplified16),
          row(46, 'Total de acogidos al RST', base.simplified18 + base.simplified16, { total: true }),
          row(47, 'Bienes con comprobante de compras, al 18 %', base.informal18), row(48, 'Bienes con comprobante de compras, al 16 %', base.informal16),
          row(49, 'Total de bienes con comprobante de compras', base.informal18 + base.informal16, { total: true }),
          row(50, 'ITBIS de personas físicas y entidades no lucrativas', c.individuals), row(51, 'ITBIS de sociedades (Norma 07-09)', c.companiesFull),
          row(52, 'ITBIS de sociedades (Normas 02-05 y 07-07)', c.companiesPartial),
          row(53, 'ITBIS de acogidos al RST, al 18 %', c.simplified18), row(54, 'ITBIS de acogidos al RST, al 16 %', c.simplified16),
          row(55, 'Total ITBIS de acogidos al RST', c.simplified18 + c.simplified16, { total: true }),
          row(56, 'ITBIS de comprobantes de compras, al 18 %', c.informal18), row(57, 'ITBIS de comprobantes de compras, al 16 %', c.informal16),
          row(58, 'Total ITBIS de comprobantes de compras', c.informal18 + c.informal16, { total: true }),
          row(60, 'Impuesto a pagar', withheld, { total: true }), row(61, 'Pagos computables a cuenta', toCents(e.withholdingPaymentsOnAccount)),
          row(62, 'Diferencia a pagar', positive(withholdingNet), { total: true }), row(63, 'Nuevo saldo a favor', positive(-withholdingNet)),
          row(67, 'Total a pagar', positive(withholdingNet), { total: true }),
          row(68, 'Total general', due + positive(withholdingNet), { total: true }),
        ],
      },
    ],
    charged: m(totalCharged), deductible: m(totalPaid), due: m(due), newCredit: m(positive(-net)), withheld: m(withheld),
    total: m(due + positive(withholdingNet)),
    negative: [operations, exempt, byDestination, taxed18, taxed16, assets, ...toCost, ...deductible, ...proportional, ...INCOME_TYPES.map(incomeOf)].some((v) => v < 0n),
  }
}
