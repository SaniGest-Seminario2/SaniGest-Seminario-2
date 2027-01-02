import { zodResolver } from '@hookform/resolvers/zod'
import { useMemo, useState, type ReactNode } from 'react'
import {
  Controller, FormProvider, useForm, useWatch, type Control, type Resolver, type UseFormSetError, type UseFormSetValue,
} from 'react-hook-form'
import { useDocumentDefaults } from '@/hooks/company-settings/useDocumentDefaults'
import { serialsProblem } from '@/services/inventory/serials'
import { useWarehouses } from '@/hooks/warehouses/useWarehouses'
import { WarehouseField } from '@/components/warehouses/WarehouseField'
import { useLazyGetCustomerQuery } from '@/apis/customers/customersApi'
import { CustomerPicker, type PickedCustomer } from '@/components/customers/CustomerPicker'
import { useLazyGetProductQuery } from '@/apis/products/productsApi'
import { ownUnitQuantity } from '@/services/products/units'
import { AddedTaxesFields } from '@/components/shared-ledger/AddedTaxesFields'
import { CashPaymentFields } from '@/components/shared-ledger/CashPaymentFields'
import { addedTaxesOf, usedTaxes, withTaxes, type AddedTaxesFormValues } from '@/services/shared-ledger/addedTaxes'
import { cashPaymentIssues, type CashPaymentValues } from '@/services/shared-ledger/cashPayment'
import { FormNotice } from '@/components/common/FormNotice'
import { UnsavedChangesDialog } from '@/components/common/UnsavedChangesDialog'
import { DATE_IN_FUTURE } from '@/shared/forms/decimalFields'
import { useSingleSubmit } from '@/hooks/common/useSingleSubmit'
import { translator } from '@/shared/i18n'
import { todayIso } from '@/shared/lib/businessDate'
import { taxableOf } from '@/shared/lib/decimal'
import { formatMoney } from '@/shared/lib/money'
import {
  Badge, Button, ConfirmDialog, Panel, SelectField, TextAreaField, TextField,
} from '@/components/ui'
import {
  previewLine, previewTotals, proposeDueDate, toInvoiceFormValues,
} from '@/services/invoices/invoiceMappers'
import {
  invoiceFormDefaults, invoiceSchema, NOTES_MAX,
  type InvoiceFormOutput, type InvoiceFormValues,
} from '@/schemas/invoices'
import { INCOME_TYPE_HINT, INCOME_TYPE_OPTIONS, RECEIPT_TYPE_OF_CUSTOMER, type InvoiceDetail, type InvoiceStatus } from '@/types/invoices'
import {
  PAYMENT_CONDITION_LABELS, PAYMENT_CONDITIONS, RECEIPT_TYPE_LABELS, RECEIPT_TYPES, type PaymentCondition,
} from '@/types/documents'
import { insufficientStock, linesOverStock, type StockByProduct } from '@/services/invoices/stockAvailability'
import { InactiveCustomerNote } from './InactiveNotes'
import { InvoiceQuotaNotice } from './InvoiceQuotaNotice'
import { SaleLinesFields } from './SaleLinesFields'
import styles from './InvoiceForm.module.css'
import { PRELIMINARY_NOTE, SERVER_TOTALS_NOTE, ADDED_TAXES_LABEL, NO_TAX_ID_HINT, SPECIAL_REGIME_HINT, ISSUE_WARNING } from '@/constants/invoices'

const t = translator('invoices')
const common = translator('common')
const doc = translator('documents')
const inventory = translator('inventory')

export type InvoiceSubmit = { values: InvoiceFormOutput; status: InvoiceStatus }

type InvoiceFormProps = {
  companyId: number
  /** Draft being edited; without it, it is a creation. */
  draft?: InvoiceDetail
  /** Saves and resolves its errors: the field ones with `setError` and the general ones in `notice`. */
  onSubmit: (submit: InvoiceSubmit, setError: UseFormSetError<InvoiceFormValues>) => Promise<void>
  /** Leaves the form; if there are changes, `UnsavedChangesDialog` asks for confirmation. */
  onCancel: () => void
  notice?: ReactNode
  /** Draft of a quote or a recurring invoice: its prices are respected even if the catalog has changed. */
  agreed?: { hint: string; prices: Readonly<Record<string, string>> }
}

/** `#editor-factura` of the mockup (pages/facturacion.html): creation and edit of drafts. */
export function InvoiceForm({ companyId, draft, onSubmit, onCancel, notice, agreed }: InvoiceFormProps) {
  const { itbisRate, creditTermDays, quantityDecimals, receiptTypes, allowNegativeStock } = useDocumentDefaults(companyId)
  // They are set on opening: settings that arrive later do not change what is already on screen.
  const [initialValues] = useState(() => (draft
    ? toInvoiceFormValues(draft, itbisRate)
    : invoiceFormDefaults({ issueDate: todayIso(), itbisRate })))
  const resolver = useMemo(
    () => zodResolver(invoiceSchema(quantityDecimals)) as unknown as Resolver<InvoiceFormValues, unknown, InvoiceFormOutput>,
    [quantityDecimals],
  )
  const form = useForm<InvoiceFormValues, unknown, InvoiceFormOutput>({ resolver, defaultValues: initialValues })
  const { control, register, handleSubmit, setError, setValue, getValues, clearErrors, formState: { errors, isDirty } } = form
  const [send, saving] = useSingleSubmit((submit: InvoiceSubmit) => onSubmit(submit, setError))
  const [fetchCustomer] = useLazyGetCustomerQuery()
  const [fetchProduct] = useLazyGetProductQuery()
  const [toIssue, setToIssue] = useState<InvoiceFormOutput | null>(null)
  const [savingAs, setSavingAs] = useState<InvoiceStatus | null>(null)

  const [customerId, customerTaxId, paymentCondition, issueDate, receiptType] = useWatch({
    control, name: ['customerId', 'customerTaxId', 'paymentCondition', 'issueDate', 'receiptType'],
  })
  const watchedLines = useWatch({ control, name: 'lines' })
  const watchedTaxes = useWatch({ control, name: 'taxes' })
  const [stocks, setStocks] = useState<StockByProduct>({})
  const warehouseId = useWatch({ control, name: 'warehouseId' })
  const { several, defaultId } = useWarehouses(companyId)

  /**
   * Issuing requires stock for the sum of each product's lines. It is reported on the field before submitting; the
   * server checks it again (the stock may change while editing). Drafts are not limited,
   * nor is a company that sells what it does not have.
   */
  function rejectOverStock(values: InvoiceFormOutput) {
    const over = linesOverStock(values.lines, stocks, allowNegativeStock)
    over.forEach(({ index, available }) => setError(`lines.${index}.quantity`, { message: insufficientStock(available) }))
    return over.length > 0
  }
  /** Issuing requires the serial number of each unit. If the product cannot be read, the server decides. */
  async function rejectMissingSerials(values: InvoiceFormOutput) {
    const problems = await Promise.all(values.lines.map(async (line) => {
      const { data } = await fetchProduct({ companyId, id: line.productId }, true)
      return data?.tracking === 'SERIAL' ? serialsProblem(line.serials ?? [], ownUnitQuantity(line) ?? line.quantity) : null
    }))
    problems.forEach((message, index) => { if (message) setError(`lines.${index}.serials`, { message }) })
    return problems.some((message) => message !== null)
  }
  /** The NCF is assigned when issuing, with the issue date: it cannot be in the future. */
  function rejectFutureDate(values: InvoiceFormOutput) {
    const future = values.issueDate > todayIso()
    if (future) setError('issueDate', { message: DATE_IN_FUTURE }, { shouldFocus: true })
    return future
  }
  /** The payment method and the account can only be missing in a draft. */
  function rejectMissingPayment(values: InvoiceFormOutput) {
    const issues = cashPaymentIssues(values)
    issues.forEach(({ path, message }, index) => setError(path, { message }, { shouldFocus: index === 0 }))
    return issues.length > 0
  }
  const isCredit = paymentCondition === 'CREDIT'
  const noTaxId = customerId !== '' && customerTaxId.trim() === ''

  // An untouched draft shows the server's amounts; when it is edited, the preview.
  const showServerTotals = draft !== undefined && !isDirty
  const taxes = showServerTotals ? draft.taxes : addedTaxesOf(watchedTaxes)
  const totals = showServerTotals ? draft.totals : withTaxes(previewTotals(watchedLines), taxes)
  const lineAmounts = watchedLines.map((line, index) => (showServerTotals && draft.lines[index] ? draft.lines[index] : previewLine(line)))

  // The chosen one stays in view even if the company no longer issues it.
  const receiptOptions = RECEIPT_TYPES.filter((value) => receiptTypes.includes(value) || value === receiptType).map((value) => ({
    value, label: RECEIPT_TYPE_LABELS[value], disabled: value !== 'CONSUMIDOR_FINAL' && noTaxId,
  }))

  /** The usual receipt of the customer's record. Without a document, or if it could not be read, final consumer or the one that was already there. */
  async function proposeReceiptType(customer: PickedCustomer) {
    clearErrors('receiptType')
    if (!customer.taxId) {
      setValue('receiptType', 'CONSUMIDOR_FINAL', { shouldDirty: true })
      return
    }
    try {
      const { fiscalReceiptType } = await fetchCustomer({ companyId, id: customer.id }, true).unwrap()
      const usual = fiscalReceiptType && RECEIPT_TYPE_OF_CUSTOMER[fiscalReceiptType]
      if (usual && getValues('customerId') === customer.id && receiptTypes.includes(usual)) setValue('receiptType', usual, { shouldDirty: true })
    } catch {
      // The one that was there stays.
    }
  }

  /** With credit the due date is proposed; with cash it is emptied (it is not accepted). */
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

  async function save(values: InvoiceFormOutput, status: InvoiceStatus) {
    setSavingAs(status)
    try {
      await send({ values, status })
    } finally {
      setSavingAs(null)
    }
  }

  return (
    <FormProvider {...form}>
    <Panel className={styles.panel}>
      <FormNotice>{notice}</FormNotice>
      {/* Enter or "Emitir factura" ask for confirmation; "Guardar borrador" saves directly. */}
      <form onSubmit={(event) => void handleSubmit(async (values) => {
        // All of them are evaluated so as to show all the errors at once.
        const rejected = [rejectFutureDate(values), rejectMissingPayment(values), rejectOverStock(values), await rejectMissingSerials(values)].includes(true)
        if (!rejected) setToIssue(values)
      })(event)} noValidate>
        <div className={styles.heading}>
          <h2>{draft ? t('editInvoice') : t('newInvoice')}</h2>
          <Badge tone="neutral">{doc('draft')}</Badge>
        </div>

        <h3>{doc('generalInfo')}</h3>
        <div className={styles.general}>
          <Controller control={control} name="customerId" render={({ field }) => (
            <CustomerPicker companyId={companyId} currentName={draft?.customerName ?? null} {...field} error={errors.customerId?.message}
              onChange={(id, customer) => {
                field.onChange(id)
                if (customer === undefined) return
                setValue('customerTaxId', customer?.taxId ?? '', { shouldDirty: true })
                if (customer) void proposeReceiptType(customer)
                else clearErrors('receiptType')
              }} />
          )} />
          {draft && customerId === draft.customerId && (
            <InactiveCustomerNote companyId={companyId} id={draft.customerId} name={draft.customerName} />
          )}
          <SelectField label={doc('receiptType')} required options={receiptOptions} {...register('receiptType')}
            hint={noTaxId ? NO_TAX_ID_HINT : receiptType === 'REGIMEN_ESPECIAL' ? SPECIAL_REGIME_HINT : undefined} error={errors.receiptType?.message} />
          <SelectField label={doc('paymentCondition')} required options={PAYMENT_CONDITIONS.map((value) => ({ value, label: PAYMENT_CONDITION_LABELS[value] }))}
            {...register('paymentCondition', { onChange: (event: { target: { value: string } }) => changePaymentCondition(event.target.value as PaymentCondition) })}
            error={errors.paymentCondition?.message} />
          <TextField label={doc('issueDate')} type="date" required {...register('issueDate')} error={errors.issueDate?.message} />
          <TextField label={doc('dueDate')} type="date" required={isCredit} disabled={!isCredit} min={isCredit ? issueDate : undefined}
            {...register('dueDate')} error={isCredit ? errors.dueDate?.message : undefined} />
          {!isCredit && (
            <CashPaymentFields control={control as unknown as Control<CashPaymentValues>}
              setValue={setValue as unknown as UseFormSetValue<CashPaymentValues>} />
          )}
          <Controller control={control} name="warehouseId" render={({ field }) => (
            <WarehouseField companyId={companyId} label={inventory('goodsFrom')} value={field.value} onChange={field.onChange} error={errors.warehouseId?.message} />
          )} />
        </div>

        <SaleLinesFields chooseLots companyId={companyId} customerId={customerId} date={issueDate} itbisRate={itbisRate} withoutItbis={receiptType === 'REGIMEN_ESPECIAL'} savedLines={draft?.lines} amounts={lineAmounts}
          warehouseId={several || warehouseId ? warehouseId || defaultId : undefined} stocks={stocks} onStocks={setStocks} fixedPrices={agreed?.prices} fixedPriceHint={agreed?.hint} />

        <div className={styles.section}><h3>{t('data607')}</h3></div>
        <div className={styles.taxes}>
          <SelectField label={doc('incomeType')} required options={INCOME_TYPE_OPTIONS} hint={INCOME_TYPE_HINT} {...register('incomeType')}
            error={errors.incomeType?.message} />
          <AddedTaxesFields control={control as unknown as Control<{ taxes: AddedTaxesFormValues }>} label={ADDED_TAXES_LABEL} net={taxableOf(totals)}
            className={styles.general} />
        </div>

        <div className={styles.notes}>
          <TextAreaField label={doc('remarks')} placeholder={t('remarksPlaceholder')} rows={3} maxLength={NOTES_MAX} {...register('notes')} error={errors.notes?.message} />
        </div>

        <dl className={styles.totals} aria-label={doc('totals')} aria-live="polite">
          <div><dt>{doc('grossSubtotal')}</dt><dd>{formatMoney(totals.subtotal)}</dd></div>
          <div><dt>{doc('discount')}</dt><dd>{formatMoney(totals.discount)}</dd></div>
          <div><dt>ITBIS</dt><dd>{formatMoney(totals.itbis)}</dd></div>
          {usedTaxes(taxes).map(({ name, label }) => <div key={name}><dt>{label}</dt><dd>{formatMoney(taxes[name])}</dd></div>)}
          <div className={styles.total}><dt>{doc('invoiceTotal')}</dt><dd>{formatMoney(totals.total)}</dd></div>
        </dl>
        <InvoiceQuotaNotice companyId={companyId} />
        <p className={styles.note}>{showServerTotals ? SERVER_TOTALS_NOTE : PRELIMINARY_NOTE}</p>

        <div className={styles.actions}>
          <Button variant="secondary" onClick={onCancel} disabled={saving}>{common('cancel')}</Button>
          <Button variant="secondary" disabled={saving} loading={savingAs === 'DRAFT'} loadingText={common('saving')}
            onClick={() => void handleSubmit((values) => save(values, 'DRAFT'))()}>
            {t('saveDraft')}
          </Button>
          <Button type="submit" disabled={saving} loading={savingAs === 'ISSUED'} loadingText={t('issuing')}>{t('issueInvoice')}</Button>
        </div>
      </form>

      <ConfirmDialog open={toIssue !== null} title={t('confirmIssue')} confirmLabel={t('issueInvoice')}
        description={<p>{ISSUE_WARNING}</p>} loading={saving}
        onConfirm={() => {
          const values = toIssue
          setToIssue(null)
          if (values) void save(values, 'ISSUED')
        }}
        onCancel={() => setToIssue(null)} />
      <UnsavedChangesDialog when={isDirty} />
    </Panel>
    </FormProvider>
  )
}
