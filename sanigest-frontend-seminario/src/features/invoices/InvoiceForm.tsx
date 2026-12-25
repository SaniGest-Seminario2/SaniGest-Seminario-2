import { zodResolver } from '@hookform/resolvers/zod'
import { skipToken } from '@reduxjs/toolkit/query'
import { useCallback, useEffect, useMemo, useState, type ReactNode } from 'react'
import {
  Controller, useFieldArray, useForm, useWatch, type Control, type Resolver, type UseFormSetError, type UseFormSetValue,
} from 'react-hook-form'
import { Link } from 'react-router'
import { useDocumentDefaults } from '@/features/company-settings/model/useDocumentDefaults'
import { usePermission } from '@/features/company/usePermission'
import { useGetCustomerQuery } from '@/features/customers/api/customersApi'
import { CustomerPicker } from '@/features/customers/CustomerPicker'
import { useGetProductQuery, useGetProductsQuery, useLazyGetProductQuery } from '@/features/products/api/productsApi'
import { useProductsAccess } from '@/features/products/model/productsAccess'
import { ProductPicker } from '@/features/products/ProductPicker'
import { CashPaymentFields } from '@/features/shared-ledger/CashPaymentFields'
import { cashPaymentIssues, type CashPaymentValues } from '@/features/shared-ledger/model/cashPayment'
import { FormNotice } from '@/shared/components/FormNotice'
import { UnsavedChangesDialog } from '@/shared/components/UnsavedChangesDialog'
import { DATE_IN_FUTURE } from '@/shared/forms/decimalFields'
import { useSingleSubmit } from '@/shared/hooks/useSingleSubmit'
import { todayIso, trimPercent } from '@/shared/lib/businessDate'
import { taxableOf } from '@/shared/lib/decimal'
import { formatMoney } from '@/shared/lib/money'
import {
  Badge, Button, ConfirmDialog, MoneyInput, Panel, SelectField, TextAreaField, TextField,
} from '@/shared/ui'
import {
  itbisOfProduct, previewLine, previewTotals, proposeDueDate, toInvoiceFormValues,
} from './model/mappers'
import {
  emptyInvoiceLine, inactiveCustomerNote, inactiveProductNote, invoiceFormDefaults, invoiceSchema, ITBIS_OPTIONS, MAX_LINES,
  NOTES_MAX,
  type InvoiceFormOutput, type InvoiceFormValues,
} from './model/schemas'
import {
  PAYMENT_CONDITION_LABELS, PAYMENT_CONDITIONS, RECEIPT_TYPE_LABELS, RECEIPT_TYPES,
  type InvoiceDetail, type InvoiceStatus, type PaymentCondition,
} from './model/types'
import { availableHint, insufficientStock, linesOverStock, type StockByProduct } from './model/stock'
import { InvoiceQuotaNotice } from './InvoiceQuotaNotice'
import styles from './InvoiceForm.module.css'

export const PRELIMINARY_NOTE = 'Cálculos preliminares; el servidor confirma los importes al guardar.'
export const SERVER_TOTALS_NOTE = 'Importes calculados por el servidor al guardar el borrador.'
export const NO_TAX_ID_HINT = 'Crédito fiscal no disponible: el cliente no tiene RNC ni cédula registrados.'
export const EMPTY_CATALOG = 'No hay productos o servicios activos.'
export const ISSUE_WARNING = 'Se asignará un NCF y la factura no podrá editarse.'

export type InvoiceSubmit = { values: InvoiceFormOutput; status: InvoiceStatus }

/** 404 (ya no existe) o `INACTIVE`: el servidor rechazará la factura con ese cliente o producto. */
const isGone = (status: string | undefined, error: unknown) =>
  status === 'INACTIVE' || (typeof error === 'object' && error !== null && 'status' in error && error.status === 404)

/** El borrador guardó un cliente que ya no está activo: se muestra su nombre guardado y se pide cambiarlo. */
function InactiveCustomerNote({ companyId, id, name }: { companyId: number; id: string; name: string }) {
  const canRead = usePermission('CUSTOMERS_READ')
  const { data, error } = useGetCustomerQuery(canRead ? { companyId, id } : skipToken)
  if (!isGone(data?.status, error)) return null
  return <p className={styles.error} role="status">{inactiveCustomerNote(name)}</p>
}

function InactiveProductNote({ companyId, id, name }: { companyId: number; id: string; name: string }) {
  const { canRead } = useProductsAccess()
  const { data, error } = useGetProductQuery(canRead ? { companyId, id } : skipToken)
  if (!isGone(data?.status, error)) return null
  return <p className={styles.error} role="status">{inactiveProductNote(name)}</p>
}

/** Lee las existencias de un producto de las líneas (ficha en caché de RTK Query) y las comunica al formulario. */
function StockReader({ companyId, id, onStock }: {
  companyId: number; id: string; onStock: (id: string, stock: string | null, price: string) => void
}) {
  const { canRead } = useProductsAccess()
  const { data } = useGetProductQuery(canRead ? { companyId, id } : skipToken)
  useEffect(() => {
    if (data) onStock(id, data.type === 'PRODUCT' ? data.currentStock : null, data.price)
  }, [data, id, onStock])
  return null
}

type InvoiceFormProps = {
  companyId: number
  /** Borrador que se edita; sin él, es un alta. */
  draft?: InvoiceDetail
  /** Guarda y resuelve sus errores: los de campo con `setError` y los generales en `notice`. */
  onSubmit: (submit: InvoiceSubmit, setError: UseFormSetError<InvoiceFormValues>) => Promise<void>
  /** Sale del formulario; si hay cambios, `UnsavedChangesDialog` pide confirmación. */
  onCancel: () => void
  notice?: ReactNode
}

/** `#editor-factura` de la maqueta (pages/facturacion.html): alta y edición de borradores. */
export function InvoiceForm({ companyId, draft, onSubmit, onCancel, notice }: InvoiceFormProps) {
  const { itbisRate, creditTermDays, quantityDecimals } = useDocumentDefaults(companyId)
  // Se fijan al abrir: una configuración que llega después no cambia lo que ya se ve.
  const [initialValues] = useState(() => (draft
    ? toInvoiceFormValues(draft, itbisRate)
    : invoiceFormDefaults({ issueDate: todayIso(), itbisRate })))
  const resolver = useMemo(
    () => zodResolver(invoiceSchema(quantityDecimals)) as unknown as Resolver<InvoiceFormValues, unknown, InvoiceFormOutput>,
    [quantityDecimals],
  )
  const {
    control, register, handleSubmit, setError, setValue, getValues, clearErrors, formState: { errors, isDirty },
  } = useForm<InvoiceFormValues, unknown, InvoiceFormOutput>({ resolver, defaultValues: initialValues })
  const lines = useFieldArray({ control, name: 'lines' })
  const [send, saving] = useSingleSubmit((submit: InvoiceSubmit) => onSubmit(submit, setError))
  const [toIssue, setToIssue] = useState<InvoiceFormOutput | null>(null)
  const [savingAs, setSavingAs] = useState<InvoiceStatus | null>(null)
  const [fetchProduct] = useLazyGetProductQuery()
  const products = useProductsAccess()
  const catalog = useGetProductsQuery(products.canRead ? { companyId, status: 'ACTIVE', size: 1 } : skipToken)

  const [customerId, customerTaxId, paymentCondition, issueDate] = useWatch({
    control, name: ['customerId', 'customerTaxId', 'paymentCondition', 'issueDate'],
  })
  const watchedLines = useWatch({ control, name: 'lines' })
  const [stocks, setStocks] = useState<StockByProduct>({})
  const onStock = useCallback((id: string, stock: string | null, price: string) => {
    setStocks((current) => (current[id] === stock ? current : { ...current, [id]: stock }))
    // El precio es siempre el del catálogo (Billing lo vuelve a tomar al guardar): un borrador antiguo se actualiza.
    getValues('lines').forEach((line, index) => {
      if (line.productId === id && line.unitPrice !== price) {
        setValue(`lines.${index}.unitPrice`, price, { shouldDirty: false })
      }
    })
  }, [getValues, setValue])
  const productIds = [...new Set(watchedLines.map((l) => l.productId).filter(Boolean))]
  const overStock = new Map(linesOverStock(watchedLines, stocks).map((o) => [o.index, o.available]))

  /**
   * Emitir exige existencias para la suma de las líneas de cada producto. Se avisa en el campo antes de enviar; el
   * servidor lo comprueba de nuevo (las existencias pueden cambiar mientras se edita). Los borradores no se limitan.
   */
  function rejectOverStock(values: InvoiceFormOutput) {
    const over = linesOverStock(values.lines, stocks)
    over.forEach(({ index, available }) => setError(`lines.${index}.quantity`, { message: insufficientStock(available) }))
    return over.length > 0
  }
  /** El NCF se asigna al emitir, con la fecha de emisión: no puede ser futura. */
  function rejectFutureDate(values: InvoiceFormOutput) {
    const future = values.issueDate > todayIso()
    if (future) setError('issueDate', { message: DATE_IN_FUTURE }, { shouldFocus: true })
    return future
  }
  /** El medio de pago y la cuenta solo pueden faltar en un borrador. */
  function rejectMissingPayment(values: InvoiceFormOutput) {
    const issues = cashPaymentIssues(values)
    issues.forEach(({ path, message }, i) => setError(path, { message }, { shouldFocus: i === 0 }))
    return issues.length > 0
  }
  const isCredit = paymentCondition === 'CREDIT'
  const noTaxId = customerId !== '' && customerTaxId.trim() === ''

  // Un borrador sin tocar muestra los importes del servidor; al editarlo, la vista previa.
  const showServerTotals = draft !== undefined && !isDirty
  const totals = showServerTotals ? draft.totals : previewTotals(watchedLines)
  const lineAmounts = watchedLines.map((line, i) => (showServerTotals && draft.lines[i] ? draft.lines[i] : previewLine(line)))

  // Tasas de la maqueta y, si un borrador guardó otra, también esa.
  const itbisOptions = [...ITBIS_OPTIONS, ...initialValues.lines
    .filter((l) => !ITBIS_OPTIONS.some((o) => o.value === l.itbis))
    .map((l) => ({ value: l.itbis, label: `${trimPercent(l.itbis)}%` }))]
  const receiptOptions = RECEIPT_TYPES.map((value) => ({
    value, label: RECEIPT_TYPE_LABELS[value], disabled: value === 'CREDITO_FISCAL' && noTaxId,
  }))

  /** Con crédito se propone el vencimiento; con contado se vacía (no se admite). */
  function changePaymentCondition(next: PaymentCondition) {
    clearErrors('dueDate')
    if (next === 'CASH') {
      setValue('dueDate', '', { shouldDirty: true })
      return
    }
    const issue = getValues('issueDate')
    if (getValues('dueDate') === '' && /^\d{4}-\d{2}-\d{2}$/.test(issue)) {
      setValue('dueDate', proposeDueDate(issue, creditTermDays), { shouldDirty: true })
    }
  }

  async function pickProduct(index: number, id: string, price: string | null) {
    setValue(`lines.${index}.unitPrice`, price ?? '0.00', { shouldDirty: true })
    setValue(`lines.${index}.itbis`, itbisRate, { shouldDirty: true })
    if (!id) return
    // La fila del listado no trae el ITBIS: se lee de la ficha del artículo. Sin ella, queda el de la configuración.
    try {
      const product = await fetchProduct({ companyId, id }, true).unwrap()
      if (getValues(`lines.${index}.productId`) === id) {
        setValue(`lines.${index}.itbis`, itbisOfProduct(product.taxRate, itbisRate), { shouldDirty: true })
      }
    } catch {
      // Se mantiene la tasa de la configuración.
    }
  }

  async function save(values: InvoiceFormOutput, status: InvoiceStatus) {
    setSavingAs(status)
    try {
      await send({ values, status })
    } finally {
      setSavingAs(null)
    }
  }

  /** Existencias del producto de la línea; si lo pedido no alcanza, el aviso (que bloqueará la emisión). */
  function stockHint(index: number) {
    const available = stocks[watchedLines[index]?.productId ?? '']
    if (available == null) return undefined
    const over = overStock.get(index)
    return over === undefined ? availableHint(available) : insufficientStock(over)
  }

  const linesError = errors.lines?.root?.message ?? errors.lines?.message
  return (
    <Panel className={styles.panel}>
      <FormNotice>{notice}</FormNotice>
      {/* Enter o "Emitir factura" piden confirmación; "Guardar borrador" guarda directamente. */}
      <form onSubmit={(event) => void handleSubmit((values) => {
        // Se evalúan todas para mostrar todos los errores a la vez.
        const rejected = [rejectFutureDate(values), rejectMissingPayment(values), rejectOverStock(values)].includes(true)
        if (!rejected) setToIssue(values)
      })(event)} noValidate>
        <div className={styles.heading}>
          <h2>{draft ? 'Editar factura' : 'Nueva factura'}</h2>
          <Badge tone="neutral">Borrador</Badge>
        </div>

        <h3>Información general</h3>
        <div className={styles.general}>
          <Controller control={control} name="customerId" render={({ field }) => (
            <CustomerPicker companyId={companyId} currentName={draft?.customerName ?? null} {...field} error={errors.customerId?.message}
              onChange={(id, customer) => {
                field.onChange(id)
                if (customer === undefined) return
                setValue('customerTaxId', customer?.taxId ?? '', { shouldDirty: true })
                // Sin documento no hay crédito fiscal: se pasa a consumidor final (el aviso explica por qué).
                if (customer && !customer.taxId && getValues('receiptType') === 'CREDITO_FISCAL') {
                  setValue('receiptType', 'CONSUMIDOR_FINAL', { shouldDirty: true })
                }
                clearErrors('receiptType')
              }} />
          )} />
          {draft && customerId === draft.customerId && (
            <InactiveCustomerNote companyId={companyId} id={draft.customerId} name={draft.customerName} />
          )}
          <SelectField label="Tipo de comprobante" required options={receiptOptions} {...register('receiptType')}
            hint={noTaxId ? NO_TAX_ID_HINT : undefined} error={errors.receiptType?.message} />
          <SelectField label="Condición de pago" required options={PAYMENT_CONDITIONS.map((value) => ({ value, label: PAYMENT_CONDITION_LABELS[value] }))}
            {...register('paymentCondition', { onChange: (event: { target: { value: string } }) => changePaymentCondition(event.target.value as PaymentCondition) })}
            error={errors.paymentCondition?.message} />
          <TextField label="Fecha de emisión" type="date" required {...register('issueDate')} error={errors.issueDate?.message} />
          <TextField label="Fecha de vencimiento" type="date" required={isCredit} disabled={!isCredit} min={isCredit ? issueDate : undefined}
            {...register('dueDate')} error={isCredit ? errors.dueDate?.message : undefined} />
          {!isCredit && (
            <CashPaymentFields control={control as unknown as Control<CashPaymentValues>}
              setValue={setValue as unknown as UseFormSetValue<CashPaymentValues>} />
          )}
        </div>

        <div className={styles.section}>
          <h3>Productos y servicios</h3>
          <Button variant="secondary" disabled={lines.fields.length >= MAX_LINES} onClick={() => lines.append(emptyInvoiceLine(itbisRate))}>
            + Agregar artículo
          </Button>
        </div>
        {catalog.data?.totalElements === 0 && (
          <p id="catalogo-aviso" className={styles.note} role="status">
            {EMPTY_CATALOG}{' '}
            {products.canCreate && <Link to="/products/new">Crear un producto o servicio</Link>}
          </p>
        )}
        {productIds.map((id) => <StockReader key={id} companyId={companyId} id={id} onStock={onStock} />)}
        {lines.fields.map((item, index) => {
          const lineErrors = errors.lines?.[index]
          const amounts = lineAmounts[index]
          const savedLine = draft?.lines[index]
          return (
            <div key={item.id} className={styles.line} role="group" aria-label={`Artículo ${index + 1}`}>
              <div className={styles.lineRow}>
                <strong>Artículo {index + 1}</strong>
                <Button variant="secondary" onClick={() => lines.remove(index)}>Eliminar</Button>
              </div>
              <Controller control={control} name={`lines.${index}.productId`} render={({ field }) => (
                <ProductPicker companyId={companyId} types={['PRODUCT', 'SERVICE']} label="Producto o servicio" markOutOfStock
                  emptyLabel="Seleccionar producto o servicio" currentName={draft?.lines[index]?.productName ?? null} {...field}
                  error={lineErrors?.productId?.message}
                  onChange={(id, product) => {
                    field.onChange(id)
                    // Precio de venta del catálogo (no editable) y su ITBIS.
                    if (product) void pickProduct(index, id, product.price)
                  }} />
              )} />
              {savedLine && watchedLines[index]?.productId === savedLine.productId && (
                <InactiveProductNote companyId={companyId} id={savedLine.productId} name={savedLine.productName} />
              )}
              <div className={styles.fields}>
                <TextField label="Cantidad" placeholder="Ej.: 2" required inputMode="decimal" autoComplete="off" {...register(`lines.${index}.quantity`)}
                  hint={stockHint(index)} error={lineErrors?.quantity?.message} />
                <Controller control={control} name={`lines.${index}.unitPrice`} render={({ field }) => (
                  <MoneyInput label="Precio unitario (RD$)" showPrefix={false} {...field} disabled
                    hint="Precio del catálogo. Para rebajarlo, usa el descuento." error={lineErrors?.unitPrice?.message} />
                )} />
                <TextField label="Descuento (%)" placeholder="Ej.: 5" inputMode="decimal" autoComplete="off" {...register(`lines.${index}.discountPercent`)}
                  error={lineErrors?.discountPercent?.message} />
                <SelectField label="ITBIS" required options={itbisOptions} {...register(`lines.${index}.itbis`)} error={lineErrors?.itbis?.message} />
              </div>
              <div className={styles.lineRow}>
                <span>Importe antes de impuestos</span>
                <strong><output>{formatMoney(amounts ? taxableOf(amounts) : '0.00')}</output></strong>
              </div>
            </div>
          )
        })}
        {linesError && <p className={styles.error} role="alert">{linesError}</p>}

        <div className={styles.notes}>
          <TextAreaField label="Observaciones" placeholder="Condiciones, garantía o información adicional para el cliente..." rows={3} maxLength={NOTES_MAX} {...register('notes')} error={errors.notes?.message} />
        </div>

        <dl className={styles.totals} aria-label="Totales" aria-live="polite">
          <div><dt>Subtotal bruto</dt><dd>{formatMoney(totals.subtotal)}</dd></div>
          <div><dt>Descuento</dt><dd>{formatMoney(totals.discount)}</dd></div>
          <div><dt>ITBIS</dt><dd>{formatMoney(totals.itbis)}</dd></div>
          <div className={styles.total}><dt>Total de la factura</dt><dd>{formatMoney(totals.total)}</dd></div>
        </dl>
        <InvoiceQuotaNotice companyId={companyId} />
        <p className={styles.note}>{showServerTotals ? SERVER_TOTALS_NOTE : PRELIMINARY_NOTE}</p>

        <div className={styles.actions}>
          <Button variant="secondary" onClick={onCancel} disabled={saving}>Cancelar</Button>
          <Button variant="secondary" disabled={saving} loading={savingAs === 'DRAFT'} loadingText="Guardando…"
            onClick={() => void handleSubmit((values) => save(values, 'DRAFT'))()}>
            Guardar borrador
          </Button>
          <Button type="submit" disabled={saving} loading={savingAs === 'ISSUED'} loadingText="Emitiendo…">Emitir factura</Button>
        </div>
      </form>

      <ConfirmDialog open={toIssue !== null} title="¿Emitir la factura?" confirmLabel="Emitir factura"
        description={<p>{ISSUE_WARNING}</p>} loading={saving}
        onConfirm={() => {
          const values = toIssue
          setToIssue(null)
          if (values) void save(values, 'ISSUED')
        }}
        onCancel={() => setToIssue(null)} />
      <UnsavedChangesDialog when={isDirty} />
    </Panel>
  )
}
