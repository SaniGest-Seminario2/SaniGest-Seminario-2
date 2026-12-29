import { skipToken } from '@reduxjs/toolkit/query'
import { useEffect, useRef, useState, type FormEvent, type ReactNode } from 'react'
import { useForm, useWatch } from 'react-hook-form'
import { Link } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { useGetCurrentSessionQuery } from '@/features/cash/api/cashApi'
import { useCashAccess } from '@/features/cash/model/cashAccess'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { useDocumentDefaults } from '@/features/company-settings/model/useDocumentDefaults'
import { useLazyGetCustomerQuery } from '@/features/customers/api/customersApi'
import { usePermission } from '@/features/company/usePermission'
import { CustomerPicker, type PickedCustomer } from '@/features/customers/CustomerPicker'
import { useCreateInvoiceMutation } from '@/features/invoices/api/invoicesApi'
import { InvoiceQuotaNotice } from '@/features/invoices/InvoiceQuotaNotice'
import { InvoicesGuard } from '@/features/invoices/InvoicesGuard'
import { MAX_LINES } from '@/features/invoices/model/schemas'
import { RECEIPT_TYPE_LABELS, RECEIPT_TYPE_OF_CUSTOMER, type CreateInvoiceRequest, type InvoiceDetail } from '@/features/invoices/model/types'
import { ReceiptPrinter, type CashGiven } from '@/features/invoices/Receipt'
import { useLazyGetProductQuery, useLazyGetProductsQuery } from '@/features/products/api/productsApi'
import type { ProductListItem } from '@/features/products/model/types'
import { useGetCustomerBalancesQuery } from '@/features/receivables/api/receivablesApi'
import { CashPaymentFields } from '@/features/shared-ledger/CashPaymentFields'
import { cashPaymentIssues, cashPaymentValues, toCashPayment, type CashPaymentValues } from '@/features/shared-ledger/model/cashPayment'
import { getErrorMessage, isApiError, isUncertainWrite } from '@/shared/api'
import { UnsavedChangesDialog } from '@/shared/components/UnsavedChangesDialog'
import { useIdempotencyKey } from '@/shared/hooks/useIdempotencyKey'
import { useSingleSubmit } from '@/shared/hooks/useSingleSubmit'
import { formatBusinessDate, todayIso } from '@/shared/lib/businessDate'
import { toCents } from '@/shared/lib/decimal'
import { formatMoney } from '@/shared/lib/money'
import { formatQuantity } from '@/shared/lib/quantity'
import { Actions, Alert, Button, DataTable, MoneyInput, PageHeader, Panel, SelectField, TextField, type Column } from '@/shared/ui'
import { CreditSaleDialog } from './CreditSaleDialog'
import { addToCart, cartTotals, changeOf, lineAmounts, lineProblems, toLines, type CartLine } from './model/cart'
import { readLastAccounts, saveLastAccount } from './model/lastAccounts'
import { notFound } from './model/texts'
import { useWalkInCustomer, WALK_IN_INACTIVE, WALK_IN_NAME } from './model/useWalkInCustomer'
import styles from './PointOfSale.module.css'

export const POS_TITLE = 'Punto de venta'
export const SCAN_LABEL = 'Código de barras, SKU o nombre'
export const EMPTY_CART = 'Pasa un artículo por el lector o escribe su nombre y pulsa Enter.'
export const NOT_ENOUGH = 'Lo recibido no alcanza para el total'
export const NO_SESSION = 'No tienes un turno de caja abierto: el efectivo de esta venta no entrará en ningún arqueo.'
export const EXPIRED_SESSION = 'Tu turno de caja venció: el efectivo de esta venta se sumará a él hasta que hagas el arqueo.'
export const UNCERTAIN = 'No sabemos si la venta se registró: la conexión tardó demasiado. Pulsa Reintentar: no se registrará dos veces.'
export const PRICE_CHANGED = 'El total cambió al registrar la venta porque se actualizó un precio del catálogo. Cobra el total de esta pantalla.'
export const OTHER_RECEIPTS_HINT = 'Regímenes especiales y gubernamental se hacen en Facturación.'
const notForSale = (name: string) => `«${name}» no está disponible para la venta.`

const SCAN_MAX = 50
const POS_RECEIPTS = ['CONSUMIDOR_FINAL', 'CREDITO_FISCAL'] as const
type PosReceipt = (typeof POS_RECEIPTS)[number]

type Sale = { invoice: InvoiceDetail; cash?: CashGiven; priceChanged: boolean }

export function PointOfSaleRoute() {
  return <InvoicesGuard need="create"><PointOfSalePage /></InvoicesGuard>
}

/** Venta rápida: emite una factura, de contado o fiada, con lo que pasa por el lector. */
function PointOfSalePage() {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const [sale, setSale] = useState<Sale | null>(null)
  return (
    <>
      <PageHeader title={POS_TITLE} description="Vende con lector de código de barras, de contado o fiado, e imprime el recibo." />
      {sale
        ? <SaleDone sale={sale} onNext={() => setSale(null)} />
        : <SaleEditor companyId={companyId} onSold={setSale} />}
    </>
  )
}

function SaleDone({ sale: { invoice, cash, priceChanged }, onNext }: { sale: Sale; onNext: () => void }) {
  const next = useRef<HTMLDivElement>(null)
  useEffect(() => next.current?.querySelector('button')?.focus(), [])
  return (
    <Panel as="section" className={styles.done}>
      <h2>Venta {invoice.number} registrada</h2>
      {invoice.paymentCondition === 'CREDIT' && <Alert>Fiado a {invoice.customerName}. Pagará a más tardar el {formatBusinessDate(invoice.dueDate)}.</Alert>}
      {priceChanged && <Alert variant="error">{PRICE_CHANGED}</Alert>}
      <dl className={styles.totals} aria-label="Resultado">
        <div><dt>Total</dt><dd>{formatMoney(invoice.totals.total)}</dd></div>
        {cash && <div><dt>Recibido</dt><dd>{formatMoney(cash.received)}</dd></div>}
        {cash && <div className={styles.total}><dt>Cambio</dt><dd>{formatMoney(cash.change)}</dd></div>}
      </dl>
      <div ref={next}><Button block onClick={onNext}>Nueva venta</Button></div>
      <ReceiptPrinter invoice={invoice} cash={cash} />
      <Link to={`/invoices/${invoice.id}`}>Ver la factura</Link>
    </Panel>
  )
}

type EditorProps = { companyId: number; onSold: (sale: Sale) => void }
type Notice = { variant: 'info' | 'error'; content: ReactNode }

function SaleEditor({ companyId, onSold }: EditorProps) {
  const { quantityDecimals, receiptTypes, creditTermDays } = useDocumentDefaults(companyId)
  const cash = useCashAccess()
  const { data: session } = useGetCurrentSessionQuery(cash.canOperate ? { companyId } : skipToken)
  const [fetchProduct] = useLazyGetProductQuery()
  const [searchProducts] = useLazyGetProductsQuery()
  const [fetchCustomer] = useLazyGetCustomerQuery()
  const [createInvoice] = useCreateInvoiceMutation()
  const walkIn = useWalkInCustomer(companyId)
  const idempotency = useIdempotencyKey()

  const [cart, setCart] = useState<CartLine[]>([])
  const [text, setText] = useState('')
  const [lookups, setLookups] = useState(0)
  const [scanError, setScanError] = useState<string | null>(null)
  const [choices, setChoices] = useState<readonly ProductListItem[]>([])
  const [customer, setCustomer] = useState<PickedCustomer | null>(null)
  const [crediting, setCrediting] = useState(false)
  const [receiptType, setReceiptType] = useState<PosReceipt>('CONSUMIDOR_FINAL')
  const [received, setReceived] = useState('')
  const [notice, setNotice] = useState<Notice | null>(null)
  /** Venta enviada sin respuesta: hasta aclararla no se cambia nada, porque pudo registrarse. */
  const [unconfirmed, setUnconfirmed] = useState<CreateInvoiceRequest | null>(null)
  const scanInput = useRef<HTMLInputElement>(null)
  const [lastAccounts] = useState(() => readLastAccounts(companyId))
  const payment = useForm<CashPaymentValues>({ defaultValues: cashPaymentValues() })
  const canReadDebt = usePermission('RECEIVABLES_READ')
  const { data: balances } = useGetCustomerBalancesQuery(canReadDebt && customer ? { companyId, customerIds: [customer.id] } : skipToken)
  const owed = balances?.find((b) => b.customerId === customer?.id)?.outstandingBalance ?? '0.00'
  const method = useWatch({ control: payment.control, name: 'paymentMethod' })

  useEffect(() => scanInput.current?.focus(), [])

  async function add(id: string) {
    const product = await fetchProduct({ companyId, id }).unwrap()
    if (!product.availableForSale || product.status !== 'ACTIVE') return setScanError(notForSale(product.name))
    setCart((current) => addToCart(current, product))
  }

  /** Lo que envía el lector, o lo escrito: primero como código exacto y, si no lo es, como búsqueda. */
  async function lookUp(value: string) {
    setLookups((n) => n + 1)
    try {
      const exact = value.length <= SCAN_MAX
        ? (await searchProducts({ companyId, code: value, status: 'ACTIVE', size: 20 }).unwrap()).items : []
      const found = exact.length > 0 ? exact : (await searchProducts({ companyId, q: value, status: 'ACTIVE', size: 20 }).unwrap()).items
      if (exact.length === 1) await add(exact[0].id)
      else if (found.length === 0) setScanError(notFound(value))
      else setChoices(found)
    } catch (error) {
      setScanError(`«${value}» no se agregó. ${getErrorMessage(error)}`)
    } finally {
      setLookups((n) => n - 1)
    }
  }

  function scan(event: FormEvent) {
    event.preventDefault()
    const value = text.trim()
    // Se vacía ya: el lector puede enviar el siguiente antes de que responda el servidor.
    setText('')
    setScanError(null)
    setChoices([])
    if (value) void lookUp(value)
  }

  function choose(product: ProductListItem) {
    setChoices([])
    setLookups((n) => n + 1)
    add(product.id).catch((error: unknown) => setScanError(getErrorMessage(error))).finally(() => setLookups((n) => n - 1))
    scanInput.current?.focus()
  }

  async function usualReceipt({ id, taxId }: PickedCustomer): Promise<PosReceipt> {
    if (!taxId) return 'CONSUMIDOR_FINAL'
    try {
      const { fiscalReceiptType } = await fetchCustomer({ companyId, id }, true).unwrap()
      const usual = fiscalReceiptType && RECEIPT_TYPE_OF_CUSTOMER[fiscalReceiptType]
      return usual === 'CREDITO_FISCAL' && receiptTypes.includes(usual) ? usual : 'CONSUMIDOR_FINAL'
    } catch {
      return 'CONSUMIDOR_FINAL'
    }
  }

  async function changeCustomer(next: PickedCustomer | null) {
    setCustomer(next)
    setReceiptType('CONSUMIDOR_FINAL')
    if (next) setReceiptType(await usualReceipt(next))
  }

  const problems = lineProblems(cart, quantityDecimals)
  const totals = cartTotals(cart)
  const isCash = method === 'CASH'
  const change = isCash ? changeOf(received, totals.total) : '0.00'
  const tooMany = cart.length > MAX_LINES
  const notReady = cart.length === 0 || tooMany || lookups > 0 || problems.some((p) => p !== null)

  async function send(body: CreateInvoiceRequest) {
    setNotice(null)
    const result = await createInvoice({ companyId, body, idempotencyKey: idempotency.keyFor(body) })
    if (result.data) {
      const invoice = result.data
      // El precio lo pone el servidor: el cambio se calcula con su total.
      const given = body.paymentMethod === 'CASH' && received !== '' ? changeOf(received, invoice.totals.total) : null
      if (body.paymentMethod && body.paymentAccount) saveLastAccount(companyId, body.paymentMethod, body.paymentAccount)
      onSold({
        invoice, cash: given === null ? undefined : { received, change: given },
        priceChanged: toCents(invoice.totals.total) !== toCents(totals.total),
      })
      return
    }
    const failure = result.error
    if (isUncertainWrite(failure)) return setUnconfirmed(body)
    setUnconfirmed(null)
    idempotency.rejected()
    const fields = Object.entries(isApiError(failure) ? failure.fieldErrors : {})
    const rejected = new Map<string, string>()
    const others: string[] = []
    for (const [field, message] of fields) {
      const line = /^lines\.(\d+)\./.exec(field)
      if (line) rejected.set(body.lines[Number(line[1])].productId, message)
      else others.push(message)
    }
    setCart((current) => current.map((l) => ({ ...l, serverError: rejected.get(l.product.id) })))
    const general = others.length > 0 ? others.join('. ') : rejected.size > 0 ? 'La venta no se registró. Revisa los artículos marcados.' : getErrorMessage(failure)
    setNotice({ variant: 'error', content: general })
  }

  async function charge() {
    const values = payment.getValues()
    const issues = cashPaymentIssues({ ...values, paymentCondition: 'CASH' })
    payment.clearErrors()
    issues.forEach(({ path, message }, i) => payment.setError(path, { message }, { shouldFocus: i === 0 }))
    if (issues.length > 0) return
    let customerId = customer?.id ?? null
    try {
      customerId ??= await walkIn()
    } catch (error) {
      return setNotice({ variant: 'error', content: `No se pudo preparar el cliente «${WALK_IN_NAME}». ${getErrorMessage(error)}` })
    }
    if (customerId === null) return setNotice({ variant: 'error', content: WALK_IN_INACTIVE })
    await send({
      customerId, receiptType, paymentCondition: 'CASH', issueDate: todayIso(), status: 'ISSUED',
      ...toCashPayment({ ...values, paymentReference: values.paymentReference.trim(), paymentCondition: 'CASH' }), lines: toLines(cart),
    })
  }
  /** Fiada: la deuda queda en Cuentas por cobrar y el dinero entra con los cobros. */
  async function giveCredit(debtor: PickedCustomer, dueDate: string) {
    await send({
      customerId: debtor.id, receiptType: debtor.id === customer?.id ? receiptType : await usualReceipt(debtor),
      paymentCondition: 'CREDIT', issueDate: todayIso(), dueDate, status: 'ISSUED', lines: toLines(cart),
    })
  }
  const [submit, saving] = useSingleSubmit((action: () => Promise<void>) => action())
  const locked = saving || unconfirmed !== null

  const setQuantity = (id: string, quantity: string) =>
    setCart((current) => current.map((l) => (l.product.id === id ? { product: l.product, quantity } : l)))

  const columns: readonly Column<CartLine>[] = [
    {
      key: 'name', header: 'Artículo',
      render: (l) => {
        const problem = problems[cart.indexOf(l)]
        return <>{l.product.name}<span className={styles.sku}>{l.product.sku} · {formatMoney(l.product.finalPrice)} con ITBIS</span>{problem && <p className={styles.error} role="alert">{problem}</p>}</>
      },
    },
    {
      key: 'quantity', header: 'Cantidad', align: 'end',
      render: (l) => (
        <input className={styles.quantity} inputMode="decimal" autoComplete="off" aria-label={`Cantidad de ${l.product.name}`} disabled={locked}
          aria-invalid={problems[cart.indexOf(l)] ? true : undefined} value={l.quantity} onChange={(e) => setQuantity(l.product.id, e.target.value)}
          onKeyDown={(e) => { if (e.key === 'Enter') scanInput.current?.focus() }} />
      ),
    },
    { key: 'total', header: 'Importe', align: 'end', render: (l) => formatMoney(lineAmounts(l).total) },
  ]

  return (
    <div className={styles.layout}>
      <Panel as="section" className={styles.cart}>
        <form onSubmit={scan} className={styles.scan}>
          <TextField ref={scanInput} label={SCAN_LABEL} autoComplete="off" maxLength={100} value={text} disabled={locked}
            error={scanError ?? undefined} onChange={(e) => setText(e.target.value)} />
          <Button type="submit" variant="secondary" disabled={locked || text.trim() === ''}>Agregar</Button>
        </form>
        {choices.length > 0 && (
          <ul className={styles.choices} aria-label="Artículos encontrados">
            {choices.map((p) => (
              <li key={p.id}>
                <Button variant="secondary" disabled={locked} onClick={() => choose(p)}>
                  {p.name} · {p.sku}{p.currentStock !== null && ` · ${formatQuantity(p.currentStock)} disponibles`}
                </Button>
              </li>
            ))}
          </ul>
        )}
        {cart.length === 0
          ? <p className={styles.empty}>{EMPTY_CART}</p>
          : <DataTable bare caption="Artículos de la venta" columns={columns} rows={cart} rowKey={(l) => l.product.id}
              actions={(l) => (
                <Button variant="link" disabled={locked} aria-label={`Quitar ${l.product.name}`}
                  onClick={() => { setCart((current) => current.filter((x) => x.product.id !== l.product.id)); scanInput.current?.focus() }}>Quitar</Button>
              )} />}
      </Panel>

      <Panel as="section" className={styles.payment}>
        <InvoiceQuotaNotice companyId={companyId} />
        {isCash && cash.canOperate && session !== undefined && (session === null || session.expired) && (
          <Alert>{session ? EXPIRED_SESSION : NO_SESSION} <Link to="/cash">{session ? 'Hacer arqueo' : 'Abrir turno'}</Link></Alert>
        )}
        <fieldset disabled={locked} className={styles.fields}>
          <CustomerPicker companyId={companyId} currentName={null} required={false} emptyLabel={WALK_IN_NAME} value={customer?.id ?? ''}
            onChange={(_id, picked) => void changeCustomer(picked ?? null)} />
          {customer && toCents(owed) > 0n && (
            <Alert>{customer.name} debe {formatMoney(owed)}.{cash.canOperate && cash.canReadReceivables && <> <Link to={`/cash?q=${encodeURIComponent(customer.name)}`}>Cobrar deuda</Link></>}</Alert>
          )}
          {customer?.taxId && (
            <SelectField label="Tipo de comprobante" value={receiptType} hint={OTHER_RECEIPTS_HINT}
              options={POS_RECEIPTS.filter((r) => receiptTypes.includes(r)).map((r) => ({ value: r, label: RECEIPT_TYPE_LABELS[r] }))}
              onChange={(e) => setReceiptType(e.target.value as PosReceipt)} />
          )}
          <CashPaymentFields control={payment.control} setValue={payment.setValue} preferredAccounts={lastAccounts} />
          {isCash && <MoneyInput label="Recibido" allowEmpty value={received} onChange={setReceived} hint="Vacío: importe exacto."
            error={change === null ? NOT_ENOUGH : undefined} />}
        </fieldset>
        <dl className={styles.totals} aria-label="Totales" aria-live="polite">
          <div><dt>Subtotal</dt><dd>{formatMoney(totals.subtotal)}</dd></div>
          <div><dt>ITBIS</dt><dd>{formatMoney(totals.itbis)}</dd></div>
          <div className={styles.total}><dt>Total</dt><dd>{formatMoney(totals.total)}</dd></div>
          {isCash && received !== '' && change !== null && <div className={styles.total}><dt>Cambio</dt><dd>{formatMoney(change)}</dd></div>}
        </dl>
        {tooMany && <Alert variant="error">Como máximo {MAX_LINES} artículos por venta.</Alert>}
        {notice && <Alert variant={notice.variant}>{notice.content}</Alert>}
        {unconfirmed && <Alert variant="error"><p>{UNCERTAIN}</p></Alert>}
        <Actions>
          {unconfirmed
            ? <Button block loading={saving} loadingText="Comprobando…" onClick={() => void submit(() => send(unconfirmed))}>Reintentar</Button>
            : <>
                <Button block loading={saving} loadingText="Registrando…" onClick={() => void submit(charge)} disabled={notReady || change === null}>
                  Cobrar {formatMoney(totals.total)}
                </Button>
                <Button block variant="secondary" disabled={saving || notReady || toCents(totals.total) === 0n} onClick={() => setCrediting(true)}>Fiar</Button>
              </>}
        </Actions>
        {crediting && (
          <CreditSaleDialog companyId={companyId} total={totals.total} creditTermDays={creditTermDays} customer={customer}
            onClose={() => setCrediting(false)}
            onConfirm={(debtor, dueDate) => { setCrediting(false); void submit(() => giveCredit(debtor, dueDate)) }} />
        )}
      </Panel>
      <UnsavedChangesDialog when={cart.length > 0} />
    </div>
  )
}
