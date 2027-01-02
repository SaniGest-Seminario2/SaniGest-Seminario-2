import { skipToken } from '@reduxjs/toolkit/query'
import { useCallback, useEffect, useRef, useState, type FormEvent, type ReactNode } from 'react'
import { useForm, useWatch } from 'react-hook-form'
import { Link } from 'react-router'
import { useGetCurrentSessionQuery } from '@/apis/cash-session/currentSessionApi'
import { useCashAccess } from '@/hooks/access/cashAccess'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { useDocumentDefaults } from '@/hooks/company-settings/useDocumentDefaults'
import { useLazyGetStockSerialsQuery } from '@/apis/inventory/inventoryApi'
import { isSerial } from '@/services/inventory/serials'
import { useWarehouses } from '@/hooks/warehouses/useWarehouses'
import { StockReader } from '@/components/inventory/StockReader'
import { StockSerialsField } from '@/components/inventory/StockSerialsField'
import { WarehouseField } from '@/components/warehouses/WarehouseField'
import type { StockByProduct } from '@/services/invoices/stockAvailability'
import { useLazyGetCustomerQuery, useGetCustomerBalancesQuery } from '@/apis/customers/customersApi'
import { usePermission } from '@/hooks/company/usePermission'
import { CustomerPicker, type PickedCustomer } from '@/components/customers/CustomerPicker'
import { useCreateInvoiceMutation } from '@/apis/invoices/invoicesApi'
import { InvoiceQuotaNotice } from '@/components/invoices/InvoiceQuotaNotice'
import { InvoicesGuard } from '@/components/invoices/InvoicesGuard'
import { MAX_LINES } from '@/schemas/invoices'
import { RECEIPT_TYPE_LABELS } from '@/types/documents'
import { RECEIPT_TYPE_OF_CUSTOMER, type CreateInvoiceRequest, type InvoiceDetail } from '@/types/invoices'
import type { CashGiven } from '@/components/invoices/PrintedReceipt'
import { ReceiptPrinter } from '@/components/invoices/ReceiptModal'
import { useLazyGetProductQuery, useLazyGetProductsQuery } from '@/apis/products/productsApi'
import { useProductsAccess } from '@/hooks/access/productsAccess'
import { useCustomerPrices } from '@/hooks/invoices/useCustomerPrices'
import type { ProductListItem } from '@/types/products'
import { CashPaymentFields } from '@/components/shared-ledger/CashPaymentFields'
import { cashPaymentIssues, cashPaymentValues, toCashPayment, type CashPaymentValues } from '@/services/shared-ledger/cashPayment'
import { getErrorMessage, isApiError, isUncertainWrite } from '@/errors/apiError'
import { UnsavedChangesDialog } from '@/components/common/UnsavedChangesDialog'
import { useIdempotencyKey } from '@/hooks/common/useIdempotencyKey'
import { useSingleSubmit } from '@/hooks/common/useSingleSubmit'
import { translator } from '@/shared/i18n'
import { formatBusinessDate, todayIso } from '@/shared/lib/businessDate'
import { toCents } from '@/shared/lib/decimal'
import { formatMoney } from '@/shared/lib/money'
import { formatQuantity } from '@/shared/lib/quantity'
import { Actions, Alert, Button, DataTable, MoneyInput, PageHeader, Panel, SelectField, TextField, type Column } from '@/components/ui'
import { CreditSaleDialog } from '@/components/pos/CreditSaleDialog'
import { belowCostNotice } from '@/services/invoices/belowCost'
import {
  addToCart, cartLineKey, cartTotals, changeOf, changeUnit, lineAmounts, lineProblems, toLines, unitsOfLine, withPrices, withSerials, type CartLine,
} from '@/services/pos/cart'
import { unitLabel, unitOfBarcode } from '@/services/products/units'
import { UnitSelect } from '@/components/products/UnitSelect'
import { readLastAccounts, saveLastAccount } from '@/services/pos/lastAccounts'
import { readLastWarehouse, saveLastWarehouse } from '@/services/pos/lastWarehouse'
import {
  notFound, POS_TITLE, SCAN_LABEL, EMPTY_CART, NOT_ENOUGH, NO_SESSION, EXPIRED_SESSION, UNCERTAIN, PRICE_CHANGED, OTHER_RECEIPTS_HINT,
} from '@/constants/pos'
import { useWalkInCustomer, useWalkInRecord, WALK_IN_INACTIVE, WALK_IN_NAME } from '@/hooks/pos/useWalkInCustomer'
import styles from '@/components/pos/PointOfSale.module.css'
const t = translator('pos')
const common = translator('common')
const doc = translator('documents')
const inventory = translator('inventory')
const notForSale = (name: string) => t('notForSale', { name })

const SCAN_MAX = 50
const POS_RECEIPTS = ['CONSUMIDOR_FINAL', 'CREDITO_FISCAL'] as const
type PosReceipt = (typeof POS_RECEIPTS)[number]

type CompletedSale = { invoice: InvoiceDetail; cash?: CashGiven; priceChanged: boolean }

export function PointOfSaleRoute() {
  return <InvoicesGuard need="create"><PointOfSalePage /></InvoicesGuard>
}

/** Quick sale: it issues an invoice, in cash or on credit, with what goes through the scanner. */
function PointOfSalePage() {
  const companyId = useActiveCompanyId() as number
  const [sale, setSale] = useState<CompletedSale | null>(null)
  return (
    <>
      <PageHeader title={POS_TITLE} description={t('description')} />
      {sale
        ? <SaleDone sale={sale} onNext={() => setSale(null)} />
        : <SaleEditor companyId={companyId} onSold={setSale} />}
    </>
  )
}

function SaleDone({ sale: { invoice, cash, priceChanged }, onNext }: { sale: CompletedSale; onNext: () => void }) {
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

type EditorProps = { companyId: number; onSold: (sale: CompletedSale) => void }
const NO_CHOICES = { items: [] }
type SaleNotice = { variant: 'info' | 'error'; content: ReactNode }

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

  /** As it was scanned, with the catalog's prices: what is sold is `cart`. */
  const [scanned, setCart] = useState<CartLine[]>([])
  const [text, setText] = useState('')
  const [lookups, setLookups] = useState(0)
  const [scanError, setScanError] = useState<string | null>(null)
  /** `code`: what was scanned, if it is the code of all of them; it says the unit. */
  const [choices, setChoices] = useState<{ items: readonly ProductListItem[]; code?: string }>(NO_CHOICES)
  const [customer, setCustomer] = useState<PickedCustomer | null>(null)
  const [crediting, setCrediting] = useState(false)
  const [receiptType, setReceiptType] = useState<PosReceipt>('CONSUMIDOR_FINAL')
  const [received, setReceived] = useState('')
  const [notice, setNotice] = useState<SaleNotice | null>(null)
  /** Sale sent without a response: until it is clarified nothing is changed, because it may have been recorded. */
  const [unconfirmed, setUnconfirmed] = useState<CreateInvoiceRequest | null>(null)
  const scanInput = useRef<HTMLInputElement>(null)
  const { several, active, defaultId } = useWarehouses(companyId)
  const [chosen, setChosen] = useState(() => readLastWarehouse(companyId))
  // The remembered one may have been deactivated. With a single one, the document does not say it.
  const warehouseId = several ? active.find((warehouse) => warehouse.id === chosen)?.id ?? defaultId : ''
  const [stocks, setStocks] = useState<{ warehouseId: string; byProduct: StockByProduct }>({ warehouseId: '', byProduct: {} })
  const onStock = useCallback((id: string, stock: string | null) => setStocks((current) => ({
    warehouseId, byProduct: { ...(current.warehouseId === warehouseId ? current.byProduct : {}), [id]: stock },
  })), [warehouseId])
  const [lastAccounts] = useState(() => readLastAccounts(companyId))
  const payment = useForm<CashPaymentValues>({ defaultValues: cashPaymentValues() })
  const canReadDebt = usePermission('RECEIVABLES_READ')
  const { data: balances } = useGetCustomerBalancesQuery(canReadDebt && customer ? { companyId, customerIds: [customer.id] } : skipToken)
  const owed = balances?.find((balance) => balance.customerId === customer?.id)?.outstandingBalance ?? '0.00'
  const method = useWatch({ control: payment.control, name: 'paymentMethod' })

  useEffect(() => scanInput.current?.focus(), [])

  async function addProduct(id: string, { serial, code }: { serial?: string; code?: string } = {}) {
    const product = await fetchProduct({ companyId, id }).unwrap()
    if (!product.availableForSale || product.status !== 'ACTIVE') return setScanError(notForSale(product.name))
    const unit = code === undefined ? undefined : unitOfBarcode(product.units, code)
    if (unit && !unit.forSale) return setScanError(t('unitNotForSale', { name: product.name, unit: unitLabel(unit.unit, unit.factor) }))
    setCart((current) => addToCart(current, product, serial, unit))
  }

  /** Product and serial number, if what was scanned is that of a unit in stock. Whoever cannot read the inventory types it in the line. */
  async function findSerial(value: string) {
    const serial = value.toUpperCase()
    if (!canSeeHistory || !isSerial(serial)) return undefined
    const { data } = await searchSerials({ companyId, query: serial, status: 'IN_STOCK', warehouseId: warehouseId || undefined, size: 20 })
    const units = data?.items.filter((knownSerial) => knownSerial.serial === serial) ?? []
    return units.length === 1 ? units[0] : undefined
  }

  /** What the scanner sends, or what was typed: first as an exact code, then as a serial number and, if it is neither, as a search. */
  async function lookUp(value: string) {
    setLookups((current) => current + 1)
    try {
      const exact = value.length <= SCAN_MAX
        ? (await searchProducts({ companyId, code: value, status: 'ACTIVE', variants: 'SELLABLE', size: 20 }).unwrap()).items : []
      const unit = exact.length === 0 ? await findSerial(value) : undefined
      if (unit) return await addProduct(unit.productId, { serial: unit.serial })
      const found = exact.length > 0 ? exact : (await searchProducts({ companyId, q: value, status: 'ACTIVE', variants: 'SELLABLE', size: 20 }).unwrap()).items
      if (exact.length === 1) await addProduct(exact[0].id, { code: value })
      else if (found.length === 0) setScanError(notFound(value))
      else setChoices({ items: found, ...(exact.length > 0 && { code: value }) })
    } catch (error) {
      setScanError(t('notAdded', { text: value, reason: getErrorMessage(error) }))
    } finally {
      setLookups((current) => current - 1)
    }
  }

  function handleScan(event: FormEvent) {
    event.preventDefault()
    const value = text.trim()
    // It is emptied right away: the scanner may send the next one before the server answers.
    setText('')
    setScanError(null)
    setChoices(NO_CHOICES)
    if (value) void lookUp(value)
  }

  function chooseProduct(product: ProductListItem) {
    setChoices(NO_CHOICES)
    setLookups((current) => current + 1)
    addProduct(product.id, { code: choices.code }).catch((error: unknown) => setScanError(getErrorMessage(error))).finally(() => setLookups((current) => current - 1))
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

  const walkInRecord = useWalkInRecord(companyId, customer === null && scanned.length > 0)
  const { prices, isFetching: pricing } = useCustomerPrices(companyId, customer?.id ?? walkInRecord.id ?? '', todayIso(),
    scanned.map(({ product, unitFactor, quantity }) => ({ productId: product.id, unitFactor, quantity })))
  const cart = withPrices(scanned, prices)
  const problems = lineProblems(cart, quantityDecimals, allowNegativeStock, stocks.warehouseId === warehouseId ? stocks.byProduct : {})
  const totals = cartTotals(cart)
  const isCash = method === 'CASH'
  const change = isCash ? changeOf(received, totals.total) : '0.00'
  const tooMany = cart.length > MAX_LINES
  const notReady = cart.length === 0 || tooMany || lookups > 0 || walkInRecord.isFetching || pricing || problems.some((problem) => problem !== null)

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
    /** By position: what was sent is the cart. */
    const rejected = new Map<number, string>()
    const others: string[] = []
    for (const [field, message] of fields) {
      const line = /^lines\.(\d+)\./.exec(field)
      if (line) rejected.set(Number(line[1]), message)
      else others.push(message)
    }
    setCart((current) => current.map((cartLine, index) => ({ ...cartLine, serverError: rejected.get(index) })))
    const general = others.length > 0 ? others.join('. ') : rejected.size > 0 ? t('notRecorded') : getErrorMessage(failure)
    setNotice({ variant: 'error', content: general })
  }

  const from = warehouseId ? { warehouseId } : {}

  async function chargeSale() {
    const values = payment.getValues()
    const issues = cashPaymentIssues({ ...values, paymentCondition: 'CASH' })
    payment.clearErrors()
    issues.forEach(({ path, message }, index) => payment.setError(path, { message }, { shouldFocus: index === 0 }))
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

  const changeLine = (key: string, change: (cartLine: CartLine) => CartLine) =>
    setCart((current) => current.map((cartLine) => (cartLineKey(cartLine) === key ? change(cartLine) : cartLine)))
  /** Of the item and, if it is not its own, of its unit. */
  const nameOf = ({ product, unit, unitFactor }: CartLine) => (unit ? `${product.name} · ${unitLabel(unit, unitFactor)}` : product.name)

  const columns: readonly Column<CartLine>[] = [
    {
      key: 'name', header: t('item'),
      render: (cartLine) => {
        const problem = problems[cart.indexOf(cartLine)]
        const costNotice = belowCostNotice({ unitPrice: cartLine.product.price, discountPercent: '', unitFactor: cartLine.unitFactor }, cartLine.product.cost)
        return <>{cartLine.product.name}<span className={styles.sku}>{t('itemDetail', { sku: cartLine.product.sku, price: formatMoney(cartLine.product.finalPrice) })}</span>
          {prices[cartLine.product.id] && <span className={styles.sku}>{prices[cartLine.product.id].priceListName}</span>}
          <UnitSelect companyId={companyId} productId={cartLine.product.id} use="forSale" label={t('unitOfItem', { name: cartLine.product.name })} disabled={locked}
            value={cartLine.unit ?? ''} factor={cartLine.unitFactor}
            onChange={(unit, _, product) => setCart((current) => changeUnit(current, cartLineKey(cartLine), product.units.find((other) => other.unit === unit)))} />
          {costNotice && <p className={styles.warning} role="status">{costNotice}</p>}
          {problem && <p className={styles.error} role="alert">{problem}</p>}</>
      },
    },
    {
      key: 'quantity', header: doc('quantity'), align: 'end',
      render: (cartLine) => (
        <input className={styles.quantity} inputMode="decimal" autoComplete="off" aria-label={t('quantityOf', { name: nameOf(cartLine) })} disabled={locked}
          aria-invalid={problems[cart.indexOf(cartLine)] ? true : undefined} value={cartLine.quantity}
          onChange={(event) => changeLine(cartLineKey(cartLine), (line) => ({ ...line, quantity: event.target.value, serverError: undefined }))}
          onKeyDown={(event) => { if (event.key === 'Enter') scanInput.current?.focus() }} />
      ),
    },
    { key: 'total', header: t('amount'), align: 'end', render: (cartLine) => formatMoney(lineAmounts(cartLine).total) },
  ]

  return (
    <div className={styles.layout}>
      <Panel as="section" className={styles.cart}>
        <form onSubmit={handleScan} className={styles.scan}>
          <TextField ref={scanInput} label={SCAN_LABEL} autoComplete="off" maxLength={100} value={text} disabled={locked}
            error={scanError ?? undefined} onChange={(event) => setText(event.target.value)} />
          <Button type="submit" variant="secondary" disabled={locked || text.trim() === ''}>{t('add')}</Button>
        </form>
        {choices.items.length > 0 && (
          <ul className={styles.choices} aria-label={t('found')}>
            {choices.items.map((choice) => (
              <li key={choice.id}>
                <Button variant="secondary" disabled={locked} onClick={() => chooseProduct(choice)}>
                  {choice.currentStock === null
                    ? t('choice', { name: choice.name, sku: choice.sku })
                    : t('choiceWithStock', { name: choice.name, sku: choice.sku, stock: formatQuantity(choice.currentStock) })}
                </Button>
              </li>
            ))}
          </ul>
        )}
        {cart.length === 0
          ? <p className={styles.empty}>{EMPTY_CART}</p>
          : <DataTable bare caption={t('cart')} columns={columns} rows={cart} rowKey={cartLineKey}
              detail={(cartLine) => cartLine.product.tracking === 'SERIAL' && (
                <StockSerialsField companyId={companyId} productId={cartLine.product.id} warehouseId={warehouseId || undefined} label={inventory('serialsOf', { name: cartLine.product.name })}
                  value={cartLine.serials ?? []} quantity={unitsOfLine(cartLine)} disabled={locked}
                  onChange={(serials) => changeLine(cartLineKey(cartLine), (line) => withSerials(line, serials))} />
              )}
              actions={(cartLine) => (
                <Button variant="link" disabled={locked} aria-label={t('removeItem', { name: nameOf(cartLine) })}
                  onClick={() => { setCart((current) => current.filter((line) => cartLineKey(line) !== cartLineKey(cartLine))); scanInput.current?.focus() }}>{t('remove')}</Button>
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
            onChange={(_customerId, picked) => void changeCustomer(picked ?? null)} />
          {customer && toCents(owed) > 0n && (
            <Alert>{t('owes', { name: customer.name, amount: formatMoney(owed) })}{cash.canOperate && cash.canReadReceivables && <> <Link to={`/cash?q=${encodeURIComponent(customer.name)}`}>{t('collectDebt')}</Link></>}</Alert>
          )}
          {customer?.taxId && (
            <SelectField label={doc('receiptType')} value={receiptType} hint={OTHER_RECEIPTS_HINT}
              options={POS_RECEIPTS.filter((row) => receiptTypes.includes(row)).map((row) => ({ value: row, label: RECEIPT_TYPE_LABELS[row] }))}
              onChange={(event) => setReceiptType(event.target.value as PosReceipt)} />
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
                <Button block loading={saving} loadingText={t('recording')} onClick={() => void submit(chargeSale)} disabled={notReady || change === null}>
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
      {warehouseId && [...new Set(cart.map(({ product }) => product.id))].map((id) => (
        <StockReader key={id} companyId={companyId} id={id} warehouseId={warehouseId} onStock={onStock} />
      ))}
      <UnsavedChangesDialog when={cart.length > 0} />
    </div>
  )
}
