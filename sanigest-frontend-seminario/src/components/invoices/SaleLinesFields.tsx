import { skipToken } from '@reduxjs/toolkit/query'
import { useCallback, useEffect, useRef, useState, type Dispatch, type SetStateAction } from 'react'
import { Controller, useFieldArray, useFormContext, useWatch } from 'react-hook-form'
import { Link } from 'react-router'
import { useDocumentDefaults } from '@/hooks/company-settings/useDocumentDefaults'
import { LotSelect } from '@/components/inventory/LotSelect'
import { quantityWith } from '@/services/inventory/serials'
import { StockReader } from '@/components/inventory/StockReader'
import { StockSerialsField } from '@/components/inventory/StockSerialsField'
import { useGetProductsQuery, useLazyGetProductQuery } from '@/apis/products/productsApi'
import { useInvoicesAccess } from '@/hooks/access/invoicesAccess'
import { useProductsAccess } from '@/hooks/access/productsAccess'
import { useCustomerPrices } from '@/hooks/invoices/useCustomerPrices'
import { ProductPicker } from '@/components/products/ProductPicker'
import { UnitSelect } from '@/components/products/UnitSelect'
import { factorOf, fromOwnUnit, OWN_UNIT_FACTOR, ownUnitQuantity, priceOfUnit } from '@/services/products/units'
import { translator } from '@/shared/i18n'
import { trimPercent } from '@/shared/lib/businessDate'
import { taxableOf, type LineAmounts } from '@/shared/lib/decimal'
import { formatMoney } from '@/shared/lib/money'
import { Button, MoneyInput, SelectField, TextField } from '@/components/ui'
import { InactiveProductNote } from './InactiveNotes'
import { itbisOfProduct } from '@/services/invoices/invoiceMappers'
import { emptyInvoiceLine, EXEMPT, ITBIS_OPTIONS, MAX_LINES, rateOf, type InvoiceLineFormValues } from '@/schemas/invoices'
import { belowCostNotice } from '@/services/invoices/belowCost'
import { availableHint, insufficientStock, linesOverStock, type StockByProduct } from '@/services/invoices/stockAvailability'
import type { InvoiceLine } from '@/types/invoices'
import type { UnitConversion } from '@/types/products'
import styles from './InvoiceForm.module.css'
import { EMPTY_CATALOG } from '@/constants/invoices'

const t = translator('invoices')
const common = translator('common')
const doc = translator('documents')

const NO_ITBIS = '0.00'
const CATALOG_PRICE_HINT = t('catalogPrice')

/** What the catalog says of a product: `cost` is `null` if the person cannot see it. */
type CatalogPrice = { price: string; cost: string | null }

type Props = {
  companyId: number
  /** With the date of the document, what decides the prices of their lists. */
  customerId: string
  date: string
  /** ITBIS rate from the settings, for the new lines. */
  itbisRate: string
  /** Special regimes receipt: what is taxed is sold at 0 %. */
  withoutItbis?: boolean
  /** Stored lines of the document being edited. */
  savedLines?: readonly InvoiceLine[]
  /** Amounts of each line. */
  amounts: readonly (LineAmounts | undefined)[]
  /** The one the goods leave from, if there are several and the document says it: its stock is the one that counts. */
  warehouseId?: string
  /** In the documents that take goods out: the lot or the serial numbers of each line can be chosen. */
  chooseLots?: boolean
  stocks: StockByProduct
  onStocks: Dispatch<SetStateAction<StockByProduct>>
  /** Price of the own unit of the products that do not use the catalog's, and why. */
  fixedPrices?: Readonly<Record<string, string>>
  fixedPriceHint?: string
}

/** Items of an invoice or quote. It goes inside a `FormProvider` whose form has `lines`. */
export function SaleLinesFields({
  companyId, customerId, date, itbisRate, withoutItbis = false, savedLines, amounts, warehouseId, chooseLots = false, stocks, onStocks,
  fixedPrices, fixedPriceHint,
}: Props) {
  const { control, register, setValue, getValues, clearErrors, formState: { errors } } = useFormContext<{ lines: InvoiceLineFormValues[] }>()
  const lines = useFieldArray({ control, name: 'lines' })
  const watchedLines = useWatch({ control, name: 'lines' })
  const { allowNegativeStock } = useDocumentDefaults(companyId)
  const [fetchProduct] = useLazyGetProductQuery()
  const products = useProductsAccess()
  const { canOverridePrices } = useInvoicesAccess()
  const [catalogPrices, setCatalogPrices] = useState<Readonly<Record<string, CatalogPrice>>>({})
  const catalog = useGetProductsQuery(products.canRead ? { companyId, status: 'ACTIVE', variants: 'SELLABLE', size: 1 } : skipToken)

  const { prices: listPrices } = useCustomerPrices(companyId, customerId, date, watchedLines)
  const priceOf = useCallback((id: string) => fixedPrices?.[id] ?? listPrices[id]?.unitPrice, [fixedPrices, listPrices])
  /** The one the line has if nobody changes it by hand. */
  function normalPriceOf({ productId, unitFactor }: Pick<InvoiceLineFormValues, 'productId' | 'unitFactor'>) {
    const ownPrice = priceOf(productId) ?? catalogPrices[productId]?.price
    return ownPrice === undefined ? undefined : priceOfUnit(ownPrice, unitFactor)
  }
  function priceHint(id: string, manual: boolean, normal: string | undefined) {
    if (manual) return normal === undefined ? t('manualPrice') : t('manualPriceInstead', { price: formatMoney(normal) })
    const source = fixedPrices?.[id] ? fixedPriceHint : listPrices[id] ? t('listPrice', { name: listPrices[id].priceListName }) : CATALOG_PRICE_HINT
    return canOverridePrices ? source : `${source} ${t('lowerWithDiscount')}`
  }

  const onStock = useCallback((id: string, stock: string | null, catalogPrice: string, cost: string | null, units: readonly UnitConversion[]) => {
    onStocks((current) => (current[id] === stock ? current : { ...current, [id]: stock }))
    setCatalogPrices((current) => (current[id]?.price === catalogPrice && current[id].cost === cost ? current : { ...current, [id]: { price: catalogPrice, cost } }))
    // Unless it was set by hand, the form does not decide the price (Billing takes it again when saving): an old document is updated.
    const ownPrice = priceOf(id) ?? catalogPrice
    getValues('lines').forEach((line, index) => {
      if (line.productId !== id) return
      const factor = factorOf(units, line)
      if (line.unit && line.unitFactor !== factor) setValue(`lines.${index}.unitFactor`, factor, { shouldDirty: false })
      const price = priceOfUnit(ownPrice, factor)
      if (!line.manualPrice && line.unitPrice !== price) setValue(`lines.${index}.unitPrice`, price, { shouldDirty: false })
    })
  }, [priceOf, getValues, onStocks, setValue])
  const productIds = [...new Set(watchedLines.map((watchedLine) => watchedLine.productId).filter(Boolean))]
  const overStock = new Map(linesOverStock(watchedLines, stocks, allowNegativeStock).map((option) => [option.index, option.available]))

  // The mockup's rates and, if the document stored another one, that one too.
  const allItbisOptions = [...ITBIS_OPTIONS, ...[...new Set((savedLines ?? []).filter((savedLine) => !savedLine.itbisExempt).map((savedLine) => savedLine.itbisRate))]
    .filter((rate) => !ITBIS_OPTIONS.some((option) => option.value === rate))
    .map((rate) => ({ value: rate, label: `${trimPercent(rate)}%` }))]
  const itbisOptions = withoutItbis ? allItbisOptions.filter((allItbisOption) => rateOf(allItbisOption.value) === NO_ITBIS) : allItbisOptions
  const defaultItbis = withoutItbis ? NO_ITBIS : itbisRate

  /** By hand, or back to the normal one: writing the normal price is not changing it. */
  function changePrice(index: number, price: string) {
    setValue(`lines.${index}.unitPrice`, price, { shouldDirty: true })
    setValue(`lines.${index}.manualPrice`, price !== normalPriceOf(getValues(`lines.${index}`)), { shouldDirty: true })
    clearErrors(`lines.${index}.unitPrice`)
  }

  /** The price is the one of the chosen unit, also if the other one's was set by hand. */
  function changeUnit(index: number, unit: string, unitFactor: string, ownPrice: string) {
    setValue(`lines.${index}.unit`, unit, { shouldDirty: true })
    setValue(`lines.${index}.unitFactor`, unitFactor, { shouldDirty: true })
    setValue(`lines.${index}.unitPrice`, priceOfUnit(priceOf(getValues(`lines.${index}.productId`)) ?? ownPrice, unitFactor), { shouldDirty: true })
    setValue(`lines.${index}.manualPrice`, false, { shouldDirty: true })
    clearErrors([`lines.${index}.unit`, `lines.${index}.quantity`, `lines.${index}.unitPrice`])
  }

  async function pickProduct(index: number, id: string, price: string | null) {
    setValue(`lines.${index}.unit`, '', { shouldDirty: true })
    setValue(`lines.${index}.unitFactor`, OWN_UNIT_FACTOR, { shouldDirty: true })
    setValue(`lines.${index}.unitPrice`, priceOfUnit(priceOf(id) ?? price ?? '0.00'), { shouldDirty: true })
    setValue(`lines.${index}.manualPrice`, false, { shouldDirty: true })
    setValue(`lines.${index}.itbis`, defaultItbis, { shouldDirty: true })
    setValue(`lines.${index}.lot`, '', { shouldDirty: true })
    setValue(`lines.${index}.serials`, [], { shouldDirty: true })
    if (id) await loadItbis(index, id)
  }

  /** The list's row does not carry the ITBIS: it is read from the item's record. Without it, the one the line had stays. */
  async function loadItbis(index: number, id: string) {
    try {
      const product = await fetchProduct({ companyId, id }, true).unwrap()
      if (getValues(`lines.${index}.productId`) !== id) return
      const itbis = itbisOfProduct(product, itbisRate)
      setValue(`lines.${index}.itbis`, taxFree.current && itbis !== EXEMPT ? NO_ITBIS : itbis, { shouldDirty: true })
    } catch {
      // The rate is kept.
    }
  }

  // When the receipt changes, the taxed lines move to 0 % or recover their item's rate.
  const taxFree = useRef(withoutItbis)
  useEffect(() => {
    if (taxFree.current === withoutItbis) return
    taxFree.current = withoutItbis
    getValues('lines').forEach((line, index) => {
      if (line.itbis === EXEMPT) return
      setValue(`lines.${index}.itbis`, withoutItbis ? NO_ITBIS : itbisRate, { shouldDirty: true })
      if (!withoutItbis && line.productId) void loadItbis(index, line.productId)
    })
  })

  /** What is owed (negative stock) is said as it is. */
  const inUnitOf = ({ unitFactor = OWN_UNIT_FACTOR }: InvoiceLineFormValues, available: string) =>
    (unitFactor === OWN_UNIT_FACTOR || available.startsWith('-') ? available : fromOwnUnit(available, unitFactor))
  /** Stock of the line's product; if it does not cover what was requested, the notice (which will block issuing). */
  function stockHint(index: number) {
    const line = watchedLines[index]
    const available = stocks[line?.productId ?? '']
    if (available == null) return undefined
    const over = overStock.get(index)
    return over === undefined ? availableHint(inUnitOf(line, available)) : insufficientStock(over)
  }

  const linesError = errors.lines?.root?.message ?? errors.lines?.message
  return (
    <>
      <div className={styles.section}>
        <h3>{doc('items')}</h3>
        <Button variant="secondary" disabled={lines.fields.length >= MAX_LINES} onClick={() => lines.append(emptyInvoiceLine(defaultItbis))}>
          {t('addItem')}
        </Button>
      </div>
      {catalog.data?.totalElements === 0 && (
        <p id="catalogo-aviso" className={styles.note} role="status">
          {EMPTY_CATALOG}{' '}
          {products.canCreate && <Link to="/products/new">{t('createItem')}</Link>}
        </p>
      )}
      {productIds.map((id) => <StockReader warehouseId={warehouseId} key={id} companyId={companyId} id={id} onStock={onStock} />)}
      {lines.fields.map((item, index) => {
        const lineErrors = errors.lines?.[index]
        const lineAmounts = amounts[index]
        const savedLine = savedLines?.[index]
        const line = watchedLines[index]
        const productId = line?.productId ?? ''
        const manual = line?.manualPrice === true
        const normalPrice = line && normalPriceOf(line)
        const costNotice = productId && line ? belowCostNotice(line, catalogPrices[productId]?.cost) : null
        return (
          <div key={item.id} className={styles.line} role="group" aria-label={t('itemNumber', { number: index + 1 })}>
            <div className={styles.lineRow}>
              <strong>{t('itemNumber', { number: index + 1 })}</strong>
              <Button variant="secondary" onClick={() => lines.remove(index)}>{common('delete')}</Button>
            </div>
            <Controller control={control} name={`lines.${index}.productId`} render={({ field }) => (
              <ProductPicker companyId={companyId} types={['PRODUCT', 'SERVICE']} label={doc('item')} markOutOfStock
                emptyLabel={t('selectItem')} currentName={savedLine?.productName ?? null} {...field}
                error={lineErrors?.productId?.message}
                onChange={(id, product) => {
                  field.onChange(id)
                  // Sale price and its ITBIS.
                  if (product) void pickProduct(index, id, product.price)
                }} />
            )} />
            {savedLine && productId === savedLine.productId && (
              <InactiveProductNote companyId={companyId} id={savedLine.productId} name={savedLine.productName} />
            )}
            <div className={styles.fields}>
              <TextField label={doc('quantity')} placeholder={t('quantityPlaceholder')} required inputMode="decimal" autoComplete="off" {...register(`lines.${index}.quantity`)}
                hint={stockHint(index)} error={lineErrors?.quantity?.message} />
              <UnitSelect companyId={companyId} productId={productId} use="forSale" value={line?.unit ?? ''} factor={line?.unitFactor} error={lineErrors?.unit?.message}
                onChange={(unit, factor, product) => changeUnit(index, unit, factor, product.price)} />
              <Controller control={control} name={`lines.${index}.unitPrice`} render={({ field }) => (
                <MoneyInput label={t('unitPriceField')} showPrefix={false} {...field} disabled={!canOverridePrices || !productId}
                  onChange={(price) => changePrice(index, price)} hint={priceHint(productId, manual, normalPrice)} error={lineErrors?.unitPrice?.message} />
              )} />
              <TextField label={t('discountField')} placeholder={t('discountPlaceholder')} inputMode="decimal" autoComplete="off" {...register(`lines.${index}.discountPercent`)}
                error={lineErrors?.discountPercent?.message} />
              <SelectField label="ITBIS" required options={itbisOptions} {...register(`lines.${index}.itbis`)} error={lineErrors?.itbis?.message} />
              {chooseLots && (
                <Controller control={control} name={`lines.${index}.lot`} render={({ field }) => (
                  <LotSelect className={styles.lot} companyId={companyId} productId={productId} warehouseId={warehouseId} value={field.value ?? ''} onChange={field.onChange}
                    error={lineErrors?.lot?.message} />
                )} />
              )}
              {chooseLots && (
                <Controller control={control} name={`lines.${index}.serials`} render={({ field }) => (
                  <StockSerialsField className={styles.serials} companyId={companyId} productId={productId} warehouseId={warehouseId} value={field.value ?? []}
                    quantity={(line && ownUnitQuantity(line)) ?? ''} error={lineErrors?.serials?.message} onChange={(serials) => {
                      const before = field.value ?? []
                      field.onChange(serials)
                      clearErrors(`lines.${index}.serials`)
                      const quantity = getValues(`lines.${index}.quantity`)
                      // Of a box, its units are not its quantity.
                      if ((line?.unitFactor ?? OWN_UNIT_FACTOR) !== OWN_UNIT_FACTOR) return
                      const next = quantityWith(quantity, before, serials)
                      if (next !== quantity) setValue(`lines.${index}.quantity`, next, { shouldDirty: true, shouldValidate: true })
                    }} />
                )} />
              )}
            </div>
            {manual && canOverridePrices && normalPrice !== undefined && (
              <Button variant="link" onClick={() => changePrice(index, normalPrice)}>{t('restorePrice')}</Button>
            )}
            {costNotice && <p className={styles.warning} role="status">{costNotice}</p>}
            <div className={styles.lineRow}>
              <span>{t('netAmount')}</span>
              <strong><output>{formatMoney(lineAmounts ? taxableOf(lineAmounts) : '0.00')}</output></strong>
            </div>
          </div>
        )
      })}
      {linesError && <p className={styles.error} role="alert">{linesError}</p>}
    </>
  )
}
