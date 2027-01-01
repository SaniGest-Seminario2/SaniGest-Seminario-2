import type { Schemas } from '@/types/api'
import { z } from 'zod'
import { INCOME_TYPES, type IncomeType } from '@/types/invoices'
import { moneyField } from '@/shared/forms/decimalFields'
import { translator } from '@/shared/i18n'
import { divideHalfUp, fromCents, percentOf, signedCents, toCents } from '@/shared/lib/decimal'
import { addMonths } from './monthClosing'

const t = translator('reports')
const common = translator('common')

/**
 * Draft of the IT-1 (the backend's docs/tax-report-it1.md): the servers give the sums and the boxes are calculated here,
 * following the DGII's instructions. The box numbers are those of the 2020 form, and their names always go in Spanish: they have
 * to be found in the Oficina Virtual.
 */

type It1Split = Schemas['It1Body.Split']

/** Bases without taxes, minus the credit notes of up to 30 days: they can be negative. */
export type SalesIt1 = Schemas['It1Body.Sales']

export type PurchasesIt1 = Schemas['It1Body.Purchases']

const ENTRY_AMOUNTS = [
  'importItbis', 'importItbisProportional', 'adjustmentAmount', 'cardWithheld', 'stateWithheld', 'compensable', 'previousCredit',
  'paymentsOnAccount', 'compensations', 'withholdingPaymentsOnAccount',
] as const
type EntryAmount = (typeof ENTRY_AMOUNTS)[number]

/** What does not come out of the registered documents and the company types. */
export type It1Entries = Record<EntryAmount, string> & { adjustmentCount: number }
export type It1Draft = Schemas['It1Body.Draft']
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

export function createIt1Schema(itbisWithheld: string) {
  const amounts = Object.fromEntries(ENTRY_AMOUNTS.map((name) => [name, moneyField()])) as Record<EntryAmount, ReturnType<typeof moneyField>>
  return z.object({ ...amounts, adjustmentCount: z.string().trim().regex(/^\d{1,6}$/, common('wholeNumber')) }).superRefine((values, context) => {
    if ((Number(values.adjustmentCount) > 0) !== (toCents(values.adjustmentAmount) > 0n)) {
      context.addIssue({ code: 'custom', path: ['adjustmentCount'], message: ADJUSTMENT_BOTH })
    }
    if (toCents(values.stateWithheld) > signedCents(itbisWithheld)) context.addIssue({ code: 'custom', path: ['stateWithheld'], message: STATE_EXCEEDS })
  })
}

/** The IT-1 is due on the 20th of the following month. */
export const it1DueDate = (month: string): string => `${addMonths(month, 1)}-20`

/** A box: `amount`, or the four columns of "ITBIS pagado". `total` highlights the ones the Oficina Virtual adds up. */
export type It1Box = { box: number; label: string; count?: number; amount: string; total?: boolean }
export type PaidBox = { box: number; label: string; columns: readonly [string, string, string, string]; total?: boolean }
export const PAID_COLUMNS = ['Compras locales', 'Servicios', 'Importaciones', 'Total']
export const COEFFICIENT_LABEL = 'Coeficiente de proporcionalidad'
export type It1Section<T = It1Box> = { title: string; boxes: T[] }

export type It1 = {
  annex: It1Section[]
  paid: It1Section<PaidBox>
  /** With two decimals, in %. */
  coefficient: string
  form: It1Section[]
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

const atLeastZero = (cents: bigint) => (cents > 0n ? cents : 0n)
const sumCents = (values: readonly bigint[]) => values.reduce((left, right) => left + right, 0n)
/** The base whose ITBIS at that rate is the given one: that way the calculated box matches what was withheld. */
const baseOf = (itbis: string, rate: bigint) => divideHalfUp(toCents(itbis) * 100n, rate)

type ColumnCents = readonly [goods: bigint, services: bigint, imports: bigint]
const addColumns = (left: ColumnCents, right: ColumnCents): ColumnCents => [left[0] + right[0], left[1] + right[1], left[2] + right[2]]
const NO_COLUMNS: ColumnCents = [0n, 0n, 0n]
const splitCents = ({ goods, services }: It1Split, imports = 0n): ColumnCents => [signedCents(goods), signedCents(services), imports]

export function calculateIt1(sales: SalesIt1, purchases: PurchasesIt1, entries: It1Entries): It1 {
  const month = fromCents
  const toBox = (box: number, label: string, cents: bigint, rest: Partial<It1Box> = {}): It1Box => ({ box, label, amount: month(cents), ...rest })
  const paidRow = (box: number, label: string, columnAmounts: ColumnCents, total = false): PaidBox => (
    { box, label, columns: [month(columnAmounts[0]), month(columnAmounts[1]), month(columnAmounts[2]), month(sumCents(columnAmounts))], total })

  // Annex A, II and IT-1, II. What is withdrawn or missing is taxed at 18 %, and the notes of more than 30 days are added back.
  const adjustment = toCents(entries.adjustmentAmount)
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

  const forms = (['cash', 'transfer', 'card', 'credit'] as const).map((field) => signedCents(sales.paymentForms[field]))
  const incomeOf = (type: IncomeType) => signedCents(sales.income.find((index) => index.incomeType === type)?.amount ?? '0.00')
    + (type === 'OPERATIONS' ? adjustment : 0n)

  // V. What was withheld from the company.
  const withheldByCustomers = signedCents(sales.itbisWithheld)
  const byState = toCents(entries.stateWithheld) > withheldByCustomers ? atLeastZero(withheldByCustomers) : toCents(entries.stateWithheld)
  const byOthers = withheldByCustomers - byState
  const byCards = toCents(entries.cardWithheld)
  const computable = byCards + byOthers + byState

  // IX. ITBIS paid. A company that sells taxed goods and services uses the box of what it sells the most.
  const toCost = splitCents(purchases.toCost)
  const deductible = splitCents(purchases.deductible, toCents(entries.importItbis))
  const [forGoods, forServices] = sales.mostlyServices ? [NO_COLUMNS, deductible] : [deductible, NO_COLUMNS]
  const proportional = splitCents(purchases.proportional, toCents(entries.importItbisProportional))
  const creditableShare = (cents: bigint) => (operations > 0n && withCredit > 0n ? divideHalfUp(cents * withCredit, operations) : 0n)
  const admitted: ColumnCents = [creditableShare(proportional[0]), creditableShare(proportional[1]), creditableShare(proportional[2])]
  const paid = addColumns(deductible, admitted)
  const coefficient = month(creditableShare(10_000n))

  // III. Settlement.
  const charged = [percentOf(taxed18, '18'), percentOf(taxed16, '16'), percentOf(assets, '18')]
  const totalCharged = sumCents(charged)
  const totalPaid = sumCents(paid)
  const [compensable, previous, onAccount, compensations] = [entries.compensable, entries.previousCredit, entries.paymentsOnAccount, entries.compensations].map(toCents)
  const net = totalCharged - totalPaid - compensable - previous - computable - onAccount - compensations

  // A. Withheld from suppliers.
  const width = purchases.withheld
  const base = {
    individuals: baseOf(width.individuals, 18n), full: baseOf(width.companiesFull, 18n), partial: divideHalfUp(toCents(width.companiesPartial) * 1000n, 54n),
    simplified18: baseOf(width.simplified18, 18n), simplified16: baseOf(width.simplified16, 16n),
    informal18: baseOf(width.informal18, 18n), informal16: baseOf(width.informal16, 16n),
  }
  const withheldCents = Object.fromEntries(Object.entries(width).map(([key, value]) => [key, toCents(value)])) as Record<keyof typeof width, bigint>
  const withheld = sumCents(Object.values(withheldCents))
  const withholdingNet = withheld - toCents(entries.withholdingPaymentsOnAccount)
  const due = atLeastZero(net)

  return {
    annex: [
      {
        title: 'II. Operaciones por tipo de comprobante, sin impuestos',
        boxes: [
          toBox(1, 'Comprobantes válidos para crédito fiscal (01 y 31)', signedCents(sales.fiscalCredit.amount), { count: sales.fiscalCredit.count }),
          toBox(2, 'Comprobantes de consumo (02 y 32)', signedCents(sales.consumer.amount), { count: sales.consumer.count }),
          toBox(4, 'Notas de crédito (04 y 34)', signedCents(sales.creditNotes.amount), { count: sales.creditNotes.count }),
          toBox(6, 'Comprobantes de regímenes especiales (14 y 44)', signedCents(sales.specialRegime.amount), { count: sales.specialRegime.count }),
          toBox(7, 'Comprobantes gubernamentales (15 y 45)', signedCents(sales.government.amount), { count: sales.government.count }),
          toBox(9, 'Otras operaciones (positivas)', adjustment + late, { count: entries.adjustmentCount + sales.lateCreditNotes.count }),
          toBox(11, 'Total de operaciones', operations, { total: true }),
        ],
      },
      {
        title: 'III. Operaciones por tipo de venta, con impuestos',
        boxes: [
          toBox(12, 'Efectivo', forms[0]), toBox(13, 'Cheque o transferencia', forms[1]), toBox(14, 'Tarjeta débito/crédito', forms[2]),
          toBox(15, 'A crédito', forms[3]), toBox(19, 'Total por tipo de venta', sumCents(forms), { total: true }),
        ],
      },
      {
        title: 'IV. Operaciones por tipo de ingreso, sin impuestos',
        boxes: [
          ...INCOME_TYPES.map((type, index) => toBox(20 + index, INCOME_BOXES[type], incomeOf(type))),
          toBox(26, 'Total por tipo de ingreso', sumCents(INCOME_TYPES.map(incomeOf)), { total: true }),
        ],
      },
      {
        title: 'V. Pagos computables por retenciones',
        boxes: [
          toBox(27, 'Retenciones de las tarjetas (Norma 08-04)', byCards), toBox(29, 'Otras retenciones (Norma 02-05)', byOthers),
          toBox(31, 'Retenciones de entidades del Estado', byState), toBox(33, 'Total de pagos computables', computable, { total: true }),
        ],
      },
      { title: 'VIII. Datos informativos', boxes: [toBox(43, 'Notas de crédito emitidas a más de 30 días de la factura', late)] },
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
          toBox(1, 'Total de operaciones del período', operations), toBox(4, 'Ventas locales de bienes o servicios exentos', exempt),
          toBox(5, 'Ventas de bienes o servicios exentos por destino', byDestination),
          toBox(9, 'Total de ingresos por operaciones no gravadas', exempt + byDestination, { total: true }),
          toBox(10, 'Total de ingresos por operaciones gravadas', taxed, { total: true }),
          toBox(11, 'Operaciones gravadas al 18 %', taxed18), toBox(12, 'Operaciones gravadas al 16 %', taxed16),
          toBox(15, 'Ventas de activos depreciables', assets),
        ],
      },
      {
        title: 'III. Liquidación',
        boxes: [
          toBox(16, 'ITBIS cobrado (18 % de la casilla 11)', charged[0]), toBox(17, 'ITBIS cobrado (16 % de la casilla 12)', charged[1]),
          toBox(20, 'ITBIS cobrado por activos depreciables (18 % de la casilla 15)', charged[2]),
          toBox(21, 'Total ITBIS cobrado', totalCharged, { total: true }),
          toBox(22, 'ITBIS pagado en compras locales', paid[0]), toBox(23, 'ITBIS pagado por servicios deducibles', paid[1]),
          toBox(24, 'ITBIS pagado en importaciones', paid[2]), toBox(25, 'Total ITBIS deducible', totalPaid, { total: true }),
          toBox(26, 'Impuesto a pagar', atLeastZero(totalCharged - totalPaid)), toBox(27, 'Saldo a favor', atLeastZero(totalPaid - totalCharged)),
          toBox(28, 'Saldos compensables autorizados', compensable), toBox(29, 'Saldo a favor anterior', previous),
          toBox(30, 'Pagos computables por retenciones', computable), toBox(31, 'Otros pagos computables a cuenta', onAccount),
          toBox(32, 'Compensaciones o reembolsos autorizados', compensations),
          toBox(33, 'Diferencia a pagar', due, { total: true }), toBox(34, 'Nuevo saldo a favor', atLeastZero(-net), { total: true }),
          toBox(38, 'Total a pagar', due, { total: true }),
        ],
      },
      {
        title: 'A. ITBIS retenido a proveedores',
        boxes: [
          toBox(39, 'Servicios de personas físicas', base.individuals), toBox(41, 'Total de personas físicas y entidades no lucrativas', base.individuals, { total: true }),
          toBox(42, 'Servicios de sociedades (Norma 07-09)', base.full), toBox(43, 'Servicios de sociedades (Normas 02-05 y 07-07)', base.partial),
          toBox(44, 'Contribuyentes acogidos al RST, al 18 %', base.simplified18), toBox(45, 'Contribuyentes acogidos al RST, al 16 %', base.simplified16),
          toBox(46, 'Total de acogidos al RST', base.simplified18 + base.simplified16, { total: true }),
          toBox(47, 'Bienes con comprobante de compras, al 18 %', base.informal18), toBox(48, 'Bienes con comprobante de compras, al 16 %', base.informal16),
          toBox(49, 'Total de bienes con comprobante de compras', base.informal18 + base.informal16, { total: true }),
          toBox(50, 'ITBIS de personas físicas y entidades no lucrativas', withheldCents.individuals), toBox(51, 'ITBIS de sociedades (Norma 07-09)', withheldCents.companiesFull),
          toBox(52, 'ITBIS de sociedades (Normas 02-05 y 07-07)', withheldCents.companiesPartial),
          toBox(53, 'ITBIS de acogidos al RST, al 18 %', withheldCents.simplified18), toBox(54, 'ITBIS de acogidos al RST, al 16 %', withheldCents.simplified16),
          toBox(55, 'Total ITBIS de acogidos al RST', withheldCents.simplified18 + withheldCents.simplified16, { total: true }),
          toBox(56, 'ITBIS de comprobantes de compras, al 18 %', withheldCents.informal18), toBox(57, 'ITBIS de comprobantes de compras, al 16 %', withheldCents.informal16),
          toBox(58, 'Total ITBIS de comprobantes de compras', withheldCents.informal18 + withheldCents.informal16, { total: true }),
          toBox(60, 'Impuesto a pagar', withheld, { total: true }), toBox(61, 'Pagos computables a cuenta', toCents(entries.withholdingPaymentsOnAccount)),
          toBox(62, 'Diferencia a pagar', atLeastZero(withholdingNet), { total: true }), toBox(63, 'Nuevo saldo a favor', atLeastZero(-withholdingNet)),
          toBox(67, 'Total a pagar', atLeastZero(withholdingNet), { total: true }),
          toBox(68, 'Total general', due + atLeastZero(withholdingNet), { total: true }),
        ],
      },
    ],
    charged: month(totalCharged), deductible: month(totalPaid), due: month(due), newCredit: month(atLeastZero(-net)), withheld: month(withheld),
    total: month(due + atLeastZero(withholdingNet)),
    negative: [operations, exempt, byDestination, taxed18, taxed16, assets, ...toCost, ...deductible, ...proportional, ...INCOME_TYPES.map(incomeOf)].some((value) => value < 0n),
  }
}
