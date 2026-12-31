import { skipToken } from '@reduxjs/toolkit/query'
import { useCallback, useEffect, useRef, useState, type FormEvent, type ReactNode } from 'react'
import { useForm, useWatch } from 'react-hook-form'
import { Link } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { useGetCurrentSessionQuery } from '@/features/cash/api/cashApi'
import { useCashAccess } from '@/features/cash/model/cashAccess'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { useDocumentDefaults } from '@/features/company-settings/model/useDocumentDefaults'
import { useLazyGetStockSerialsQuery } from '@/features/inventory/api/inventoryApi'
import { isSerial } from '@/features/inventory/model/serials'
import { useWarehouses } from '@/features/inventory/model/useWarehouses'
import { StockReader } from '@/features/inventory/StockReader'
import { StockSerialsField } from '@/features/inventory/StockSerialsField'
import { WarehouseField } from '@/features/inventory/WarehouseField'
import type { StockByProduct } from '@/features/invoices/model/stock'
import { useLazyGetCustomerQuery } from '@/features/customers/api/customersApi'
import { usePermission } from '@/features/company/usePermission'
import { CustomerPicker, type PickedCustomer } from '@/features/customers/CustomerPicker'
import { useCreateInvoiceMutation } from '@/features/invoices/api/invoicesApi'
import { InvoiceQuotaNotice } from '@/features/invoices/InvoiceQuotaNotice'
import { InvoicesGuard } from '@/features/invoices/InvoicesGuard'
import { MAX_LINES } from '@/features/invoices/model/schemas'
import { RECEIPT_TYPE_LABELS, RECEIPT_TYPE_OF_CUSTOMER, type CreateInvoiceRequest, type InvoiceDetail } from '@/features/invoices/model/types'
import type { CashGiven } from '@/features/invoices/PrintedReceipt'
import { ReceiptPrinter } from '@/features/invoices/Receipt'
import { useLazyGetProductQuery, useLazyGetProductsQuery } from '@/features/products/api/productsApi'
import { useProductsAccess } from '@/features/products/model/productsAccess'
import type { ProductListItem } from '@/features/products/model/types'
import { useGetCustomerBalancesQuery } from '@/features/receivables/api/receivablesApi'
import { CashPaymentFields } from '@/features/shared-ledger/CashPaymentFields'
import { cashPaymentIssues, cashPaymentValues, toCashPayment, type CashPaymentValues } from '@/features/shared-ledger/model/cashPayment'
import { getErrorMessage, isApiError, isUncertainWrite } from '@/shared/api'
import { UnsavedChangesDialog } from '@/shared/components/UnsavedChangesDialog'
import { useIdempotencyKey } from '@/shared/hooks/useIdempotencyKey'
import { useSingleSubmit } from '@/shared/hooks/useSingleSubmit'
import { translator } from '@/shared/i18n'
import { formatBusinessDate, todayIso } from '@/shared/lib/businessDate'
import { toCents } from '@/shared/lib/decimal'
import { formatMoney } from '@/shared/lib/money'
import { formatQuantity } from '@/shared/lib/quantity'
import { Actions, Alert, Button, DataTable, MoneyInput, PageHeader, Panel, SelectField, TextField, type Column } from '@/shared/ui'
import { CreditSaleDialog } from './CreditSaleDialog'
import { addToCart, cartTotals, changeOf, lineAmounts, lineProblems, toLines, withSerials, type CartLine } from './model/cart'
import { readLastAccounts, saveLastAccount } from './model/lastAccounts'
import { readLastWarehouse, saveLastWarehouse } from './model/lastWarehouse'
import { notFound } from './model/texts'
import { useWalkInCustomer, WALK_IN_INACTIVE, WALK_IN_NAME } from './model/useWalkInCustomer'
import styles from './PointOfSale.module.css'
import { POS_TITLE, SCAN_LABEL, EMPTY_CART, NOT_ENOUGH, NO_SESSION, EXPIRED_SESSION, UNCERTAIN, PRICE_CHANGED, OTHER_RECEIPTS_HINT } from './model/texts'

const t = translator('pos')
const common = translator('common')
const doc = translator('documents')
const inventory = translator('inventory')
const notForSale = (name: string) => t('notForSale', { name })

const SCAN_MAX = 50
const POS_RECEIPTS = ['CONSUMIDOR_FINAL', 'CREDITO_FISCAL'] as const
type PosReceipt = (typeof POS_RECEIPTS)[number]

type Sale = { invoice: InvoiceDetail; cash?: CashGiven; priceChanged: boolean }

export function PointOfSaleRoute() {
  return <InvoicesGuard need="create"><PointOfSalePage /></InvoicesGuard>
}

/** Quick sale: it issues an invoice, in cash or on credit, with what goes through the scanner. */
function PointOfSalePage() {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const [sale, setSale] = useState<Sale | null>(null)
  return (
    <>
      <PageHeader title={POS_TITLE} description={t('description')} />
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
      <h2>{t('recorded', { number: invoice.number })}</h2>
      {invoice.paymentCondition === 'CREDIT' && <Alert>{t('creditedTo', { name: invoice.customerName, date: formatBusinessDate(invoice.dueDate) })}</Alert>}
      {priceChanged && <Alert variant="error">{PRICE_CHANGED}</Alert>}
      <dl className={styles.totals} aria-label={t('result')}>
        <div><dt>{doc('total')}</dt><dd>{formatMoney(invoice.totals.total)}</dd></div>
        {cash && <div><dt>{t('received')}</dt><dd>{formatMoney(cash.received)}</dd></div>}
        {cash && <div className={styles.total}><dt>{t('change')}</dt><dd>{formatMoney(cash.change)}</dd></div>}
      </dl>
      <div ref={next}><Button block onClick={onNext}>{t('newSale')}</Button></div>
      <ReceiptPrinter invoice={invoice} cash={cash} />
      <Link to={`/invoices/${invoice.id}`}>{t('viewInvoice')}</Link>
    </Panel>
  )
}

type EditorProps = { companyId: number; onSold: (sale: Sale) => void }
type Notice = { variant: 'info' | 'error'; content: ReactNode }

function SaleEditor({ companyId, onSold }: EditorProps) {
  const { quantityDecimals, receiptTypes, creditTermDays, allowNegativeStock } = useDocumentDefaults(companyId)
  const cash = useCashAccess()
  const { data: session } = useGetCurrentSessionQuery(cash.canOperate ? { companyId } : skipToken)
  const [fetchProduct] = useLazyGetProductQuery()
  const [searchProducts] = useLazyGetProductsQuery()
  const [searchSerials] = useLazyGetStockSerialsQuery()
  const { canSeeHistory } = useProductsAccess()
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
  /** Sale sent without a response: until it is clarified nothing is changed, because it may have been recorded. */
  const [unconfirmed, setUnconfirmed] = useState<CreateInvoiceRequest | null>(null)
  const scanInput = useRef<HTMLInputElement>(null)
  const { several, active, defaultId } = useWarehouses(companyId)
  const [chosen, setChosen] = useState(() => readLastWarehouse(companyId))
  // The remembered one may have been deactivated. With a single one, the document does not say it.
  const warehouseId = several ? active.find((w) => w.id === chosen)?.id ?? defaultId : ''
  const [stocks, setStocks] = useState<{ warehouseId: string; byProduct: StockByProduct }>({ warehouseId: '', byProduct: {} })
  const onStock = useCallback((id: string, stock: string | null) => setStocks((current) => ({
    warehouseId, byProduct: { ...(current.warehouseId === warehouseId ? current.byProduct : {}), [id]: stock },
  })), [warehouseId])
  const [lastAccounts] = useState(() => readLastAccounts(companyId))
  const payment = useForm<CashPaymentValues>({ defaultValues: cashPaymentValues() })
  const canReadDebt = usePermission('RECEIVABLES_READ')
  const { data: balances } = useGetCustomerBalancesQuery(canReadDebt && customer ? { companyId, customerIds: [customer.id] } : skipToken)
  const owed = balances?.find((b) => b.customerId === customer?.id)?.outstandingBalance ?? '0.00'
  const method = useWatch({ control: payment.control, name: 'paymentMethod' })

  useEffect(() => scanInput.current?.focus(), [])

  async function add(id: string, serial?: string) {
    const product = await fetchProduct({ companyId, id }).unwrap()
    if (!product.availableForSale || product.status !== 'ACTIVE') return setScanError(notForSale(product.name))
    setCart((current) => addToCart(current, product, serial))
  }

  /** Product and serial number, if what was scanned is that of a unit in stock. Whoever cannot read the inventory types it in the line. */
  async function findSerial(value: string) {
    const serial = value.toUpperCase()
    if (!canSeeHistory || !isSerial(serial)) return undefined
    const { data } = await searchSerials({ companyId, query: serial, status: 'IN_STOCK', warehouseId: warehouseId || undefined, size: 20 })
    const units = data?.items.filter((s) => s.serial === serial) ?? []
    return units.length === 1 ? units[0] : undefined
  }

  /** What the scanner sends, or what was typed: first as an exact code, then as a serial number and, if it is neither, as a search. */
  async function lookUp(value: string) {
    setLookups((n) => n + 1)
    try {
      const exact = value.length <= SCAN_MAX
        ? (await searchProducts({ companyId, code: value, status: 'ACTIVE', size: 20 }).unwrap()).items : []
      const unit = exact.length === 0 ? await findSerial(value) : undefined
      if (unit) return await add(unit.productId, unit.serial)
      const found = exact.length > 0 ? exact : (await searchProducts({ companyId, q: value, status: 'ACTIVE', size: 20 }).unwrap()).items
      if (exact.length === 1) await add(exact[0].id)
      else if (found.length === 0) setScanError(notFound(value))
      else setChoices(found)
    } catch (error) {
      setScanError(t('notAdded', { text: value, reason: getErrorMessage(error) }))
    } finally {
      setLookups((n) => n - 1)
    }
  }

  function scan(event: FormEvent) {
    event.preventDefault()
    const value = text.trim()
    // It is emptied right away: the scanner may send the next one before the server answers.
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

  const problems = lineProblems(cart, quantityDecimals, allowNegativeStock, stocks.warehouseId === warehouseId ? stocks.byProduct : {})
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
      // The server sets the price: the change is calculated with its total.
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
    const general = others.length > 0 ? others.join('. ') : rejected.size > 0 ? t('notRecorded') : getErrorMessage(failure)
    setNotice({ variant: 'error', content: general })
  }

  const from = warehouseId ? { warehouseId } : {}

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
      return setNotice({ variant: 'error', content: t('walkInFailed', { name: WALK_IN_NAME, reason: getErrorMessage(error) }) })
    }
    if (customerId === null) return setNotice({ variant: 'error', content: WALK_IN_INACTIVE })
    await send({
      customerId, receiptType, paymentCondition: 'CASH', issueDate: todayIso(), status: 'ISSUED',
      ...toCashPayment({ ...values, paymentReference: values.paymentReference.trim(), paymentCondition: 'CASH' }), ...from, lines: toLines(cart),
    })
  }
  /** On credit: the debt stays in Cuentas por cobrar and the money comes in with the collections. */
  async function giveCredit(debtor: PickedCustomer, dueDate: string) {
    await send({
      customerId: debtor.id, receiptType: debtor.id === customer?.id ? receiptType : await usualReceipt(debtor),
      paymentCondition: 'CREDIT', issueDate: todayIso(), dueDate, status: 'ISSUED', ...from, lines: toLines(cart),
    })
  }
  const [submit, saving] = useSingleSubmit((action: () => Promise<void>) => action())
  const locked = saving || unconfirmed !== null

  const setQuantity = (id: string, quantity: string) =>
    setCart((current) => current.map((l) => (l.product.id === id ? { product: l.product, quantity, ...(l.serials && { serials: l.serials }) } : l)))
  const setSerials = (id: string, serials: string[]) =>
    setCart((current) => current.map((l) => (l.product.id === id ? withSerials(l, serials) : l)))

  const columns: readonly Column<CartLine>[] = [
    {
      key: 'name', header: t('item'),
      render: (l) => {
        const problem = problems[cart.indexOf(l)]
        return <>{l.product.name}<span className={styles.sku}>{t('itemDetail', { sku: l.product.sku, price: formatMoney(l.product.finalPrice) })}</span>
          {problem && <p className={styles.error} role="alert">{problem}</p>}</>
      },
    },
    {
      key: 'quantity', header: doc('quantity'), align: 'end',
      render: (l) => (
        <input className={styles.quantity} inputMode="decimal" autoComplete="off" aria-label={t('quantityOf', { name: l.product.name })} disabled={locked}
          aria-invalid={problems[cart.indexOf(l)] ? true : undefined} value={l.quantity} onChange={(e) => setQuantity(l.product.id, e.target.value)}
          onKeyDown={(e) => { if (e.key === 'Enter') scanInput.current?.focus() }} />
      ),
    },
    { key: 'total', header: t('amount'), align: 'end', render: (l) => formatMoney(lineAmounts(l).total) },
  ]

  return (
    <div className={styles.layout}>
      <Panel as="section" className={styles.cart}>
        <form onSubmit={scan} className={styles.scan}>
          <TextField ref={scanInput} label={SCAN_LABEL} autoComplete="off" maxLength={100} value={text} disabled={locked}
            error={scanError ?? undefined} onChange={(e) => setText(e.target.value)} />
          <Button type="submit" variant="secondary" disabled={locked || text.trim() === ''}>{t('add')}</Button>
        </form>
        {choices.length > 0 && (
          <ul className={styles.choices} aria-label={t('found')}>
            {choices.map((p) => (
              <li key={p.id}>
                <Button variant="secondary" disabled={locked} onClick={() => choose(p)}>
                  {p.currentStock === null
                    ? t('choice', { name: p.name, sku: p.sku })
                    : t('choiceWithStock', { name: p.name, sku: p.sku, stock: formatQuantity(p.currentStock) })}
                </Button>
              </li>
            ))}
          </ul>
        )}
        {cart.length === 0
          ? <p className={styles.empty}>{EMPTY_CART}</p>
          : <DataTable bare caption={t('cart')} columns={columns} rows={cart} rowKey={(l) => l.product.id}
              detail={(l) => l.product.tracking === 'SERIAL' && (
                <StockSerialsField companyId={companyId} productId={l.product.id} warehouseId={warehouseId || undefined} label={inventory('serialsOf', { name: l.product.name })}
                  value={l.serials ?? []} quantity={l.quantity} disabled={locked} onChange={(serials) => setSerials(l.product.id, serials)} />
              )}
              actions={(l) => (
                <Button variant="link" disabled={locked} aria-label={t('removeItem', { name: l.product.name })}
                  onClick={() => { setCart((current) => current.filter((x) => x.product.id !== l.product.id)); scanInput.current?.focus() }}>{t('remove')}</Button>
              )} />}
      </Panel>

      <Panel as="section" className={styles.payment}>
        <InvoiceQuotaNotice companyId={companyId} />
        {isCash && cash.canOperate && session !== undefined && (session === null || session.expired) && (
          <Alert>{session ? EXPIRED_SESSION : NO_SESSION} <Link to="/cash">{session ? t('countCash') : t('openShift')}</Link></Alert>
        )}
        <fieldset disabled={locked} className={styles.fields}>
          <WarehouseField companyId={companyId} label={inventory('sellFrom')} value={warehouseId}
            onChange={(id) => { setChosen(id); saveLastWarehouse(companyId, id) }} />
          <CustomerPicker companyId={companyId} currentName={null} required={false} emptyLabel={WALK_IN_NAME} value={customer?.id ?? ''}
            onChange={(_id, picked) => void changeCustomer(picked ?? null)} />
          {customer && toCents(owed) > 0n && (
            <Alert>{t('owes', { name: customer.name, amount: formatMoney(owed) })}{cash.canOperate && cash.canReadReceivables && <> <Link to={`/cash?q=${encodeURIComponent(customer.name)}`}>{t('collectDebt')}</Link></>}</Alert>
          )}
          {customer?.taxId && (
            <SelectField label={doc('receiptType')} value={receiptType} hint={OTHER_RECEIPTS_HINT}
              options={POS_RECEIPTS.filter((r) => receiptTypes.includes(r)).map((r) => ({ value: r, label: RECEIPT_TYPE_LABELS[r] }))}
              onChange={(e) => setReceiptType(e.target.value as PosReceipt)} />
          )}
          <CashPaymentFields control={payment.control} setValue={payment.setValue} preferredAccounts={lastAccounts} />
          {isCash && <MoneyInput label={t('received')} allowEmpty value={received} onChange={setReceived} hint={t('exactAmount')}
            error={change === null ? NOT_ENOUGH : undefined} />}
        </fieldset>
        <dl className={styles.totals} aria-label={doc('totals')} aria-live="polite">
          <div><dt>{doc('subtotal')}</dt><dd>{formatMoney(totals.subtotal)}</dd></div>
          <div><dt>ITBIS</dt><dd>{formatMoney(totals.itbis)}</dd></div>
          <div className={styles.total}><dt>{doc('total')}</dt><dd>{formatMoney(totals.total)}</dd></div>
          {isCash && received !== '' && change !== null && <div className={styles.total}><dt>{t('change')}</dt><dd>{formatMoney(change)}</dd></div>}
        </dl>
        {tooMany && <Alert variant="error">{t('tooMany', { max: MAX_LINES })}</Alert>}
        {notice && <Alert variant={notice.variant}>{notice.content}</Alert>}
        {unconfirmed && <Alert variant="error"><p>{UNCERTAIN}</p></Alert>}
        <Actions>
          {unconfirmed
            ? <Button block loading={saving} loadingText={t('checking')} onClick={() => void submit(() => send(unconfirmed))}>{common('retry')}</Button>
            : <>
                <Button block loading={saving} loadingText={t('recording')} onClick={() => void submit(charge)} disabled={notReady || change === null}>
                  {t('charge', { amount: formatMoney(totals.total) })}
                </Button>
                <Button block variant="secondary" disabled={saving || notReady || toCents(totals.total) === 0n} onClick={() => setCrediting(true)}>{t('sellOnCredit')}</Button>
              </>}
        </Actions>
        {crediting && (
          <CreditSaleDialog companyId={companyId} total={totals.total} creditTermDays={creditTermDays} customer={customer}
            onClose={() => setCrediting(false)}
            onConfirm={(debtor, dueDate) => { setCrediting(false); void submit(() => giveCredit(debtor, dueDate)) }} />
        )}
      </Panel>
      {warehouseId && cart.map(({ product }) => (
        <StockReader key={product.id} companyId={companyId} id={product.id} warehouseId={warehouseId} onStock={onStock} />
      ))}
      <UnsavedChangesDialog when={cart.length > 0} />
    </div>
  )
}
