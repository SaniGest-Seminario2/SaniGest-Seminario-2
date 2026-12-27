import { zodResolver } from '@hookform/resolvers/zod'
import { useMemo, useState, type ReactNode } from 'react'
import {
  Controller, FormProvider, useForm, useWatch, type Control, type Resolver, type UseFormSetError, type UseFormSetValue,
} from 'react-hook-form'
import { useDocumentDefaults } from '@/features/company-settings/model/useDocumentDefaults'
import { useLazyGetCustomerQuery } from '@/features/customers/api/customersApi'
import { CustomerPicker, type PickedCustomer } from '@/features/customers/CustomerPicker'
import { AddedTaxesFields } from '@/features/shared-ledger/AddedTaxesFields'
import { CashPaymentFields } from '@/features/shared-ledger/CashPaymentFields'
import { addedTaxesOf, usedTaxes, withTaxes, type AddedTaxesFormValues } from '@/features/shared-ledger/model/addedTaxes'
import { cashPaymentIssues, type CashPaymentValues } from '@/features/shared-ledger/model/cashPayment'
import { FormNotice } from '@/shared/components/FormNotice'
import { UnsavedChangesDialog } from '@/shared/components/UnsavedChangesDialog'
import { DATE_IN_FUTURE } from '@/shared/forms/decimalFields'
import { useSingleSubmit } from '@/shared/hooks/useSingleSubmit'
import { todayIso } from '@/shared/lib/businessDate'
import { taxableOf } from '@/shared/lib/decimal'
import { formatMoney } from '@/shared/lib/money'
import {
  Badge, Button, ConfirmDialog, Panel, SelectField, TextAreaField, TextField,
} from '@/shared/ui'
import {
  previewLine, previewTotals, proposeDueDate, toInvoiceFormValues,
} from './model/mappers'
import {
  invoiceFormDefaults, invoiceSchema, NOTES_MAX,
  type InvoiceFormOutput, type InvoiceFormValues,
} from './model/schemas'
import {
  INCOME_TYPE_HINT, INCOME_TYPE_OPTIONS, PAYMENT_CONDITION_LABELS, PAYMENT_CONDITIONS, RECEIPT_TYPE_LABELS, RECEIPT_TYPE_OF_CUSTOMER,
  RECEIPT_TYPES,
  type InvoiceDetail, type InvoiceStatus, type PaymentCondition,
} from './model/types'
import { insufficientStock, linesOverStock, type StockByProduct } from './model/stock'
import { InactiveCustomerNote } from './InactiveNotes'
import { InvoiceQuotaNotice } from './InvoiceQuotaNotice'
import { SaleLinesFields } from './SaleLinesFields'
import styles from './InvoiceForm.module.css'

export const PRELIMINARY_NOTE = 'Cálculos preliminares: los importes se confirman al guardar.'
export const SERVER_TOTALS_NOTE = 'Importes calculados al guardar el borrador.'
export const ADDED_TAXES_LABEL = 'La factura cobra propina legal, selectivo u otros impuestos'
export const NO_TAX_ID_HINT = 'Solo consumidor final: el cliente no tiene RNC ni cédula registrados.'
export const SPECIAL_REGIME_HINT = 'Se factura sin ITBIS. El cliente debe estar acogido a una ley de incentivo.'
export const ISSUE_WARNING = 'Se asignará un NCF y la factura no podrá editarse.'

export type InvoiceSubmit = { values: InvoiceFormOutput; status: InvoiceStatus }

type InvoiceFormProps = {
  companyId: number
  /** Borrador que se edita; sin él, es un alta. */
  draft?: InvoiceDetail
  /** Guarda y resuelve sus errores: los de campo con `setError` y los generales en `notice`. */
  onSubmit: (submit: InvoiceSubmit, setError: UseFormSetError<InvoiceFormValues>) => Promise<void>
  /** Sale del formulario; si hay cambios, `UnsavedChangesDialog` pide confirmación. */
  onCancel: () => void
  notice?: ReactNode
  /** Borrador de una cotización o una factura recurrente: sus precios se respetan aunque el catálogo haya cambiado. */
  agreed?: { hint: string; prices: Readonly<Record<string, string>> }
}

/** `#editor-factura` de la maqueta (pages/facturacion.html): alta y edición de borradores. */
export function InvoiceForm({ companyId, draft, onSubmit, onCancel, notice, agreed }: InvoiceFormProps) {
  const { itbisRate, creditTermDays, quantityDecimals, receiptTypes } = useDocumentDefaults(companyId)
  // Se fijan al abrir: una configuración que llega después no cambia lo que ya se ve.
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
  const [toIssue, setToIssue] = useState<InvoiceFormOutput | null>(null)
  const [savingAs, setSavingAs] = useState<InvoiceStatus | null>(null)

  const [customerId, customerTaxId, paymentCondition, issueDate, receiptType] = useWatch({
    control, name: ['customerId', 'customerTaxId', 'paymentCondition', 'issueDate', 'receiptType'],
  })
  const watchedLines = useWatch({ control, name: 'lines' })
  const watchedTaxes = useWatch({ control, name: 'taxes' })
  const [stocks, setStocks] = useState<StockByProduct>({})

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
  const taxes = showServerTotals ? draft.taxes : addedTaxesOf(watchedTaxes)
  const totals = showServerTotals ? draft.totals : withTaxes(previewTotals(watchedLines), taxes)
  const lineAmounts = watchedLines.map((line, i) => (showServerTotals && draft.lines[i] ? draft.lines[i] : previewLine(line)))

  // El elegido sigue a la vista aunque la empresa ya no lo emita.
  const receiptOptions = RECEIPT_TYPES.filter((value) => receiptTypes.includes(value) || value === receiptType).map((value) => ({
    value, label: RECEIPT_TYPE_LABELS[value], disabled: value !== 'CONSUMIDOR_FINAL' && noTaxId,
  }))

  /** El comprobante habitual de la ficha del cliente. Sin documento, o si no se pudo leer, consumidor final o el que ya estaba. */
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
      // Se queda el que estaba.
    }
  }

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
                if (customer) void proposeReceiptType(customer)
                else clearErrors('receiptType')
              }} />
          )} />
          {draft && customerId === draft.customerId && (
            <InactiveCustomerNote companyId={companyId} id={draft.customerId} name={draft.customerName} />
          )}
          <SelectField label="Tipo de comprobante" required options={receiptOptions} {...register('receiptType')}
            hint={noTaxId ? NO_TAX_ID_HINT : receiptType === 'REGIMEN_ESPECIAL' ? SPECIAL_REGIME_HINT : undefined} error={errors.receiptType?.message} />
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

        <SaleLinesFields companyId={companyId} itbisRate={itbisRate} withoutItbis={receiptType === 'REGIMEN_ESPECIAL'} savedLines={draft?.lines} amounts={lineAmounts}
          stocks={stocks} onStocks={setStocks} fixedPrices={agreed?.prices} fixedPriceHint={agreed?.hint} />

        <div className={styles.section}><h3>Datos para el 607</h3></div>
        <div className={styles.taxes}>
          <SelectField label="Tipo de ingreso" required options={INCOME_TYPE_OPTIONS} hint={INCOME_TYPE_HINT} {...register('incomeType')}
            error={errors.incomeType?.message} />
          <AddedTaxesFields control={control as unknown as Control<{ taxes: AddedTaxesFormValues }>} label={ADDED_TAXES_LABEL} net={taxableOf(totals)}
            className={styles.general} />
        </div>

        <div className={styles.notes}>
          <TextAreaField label="Observaciones" placeholder="Condiciones, garantía o información adicional para el cliente..." rows={3} maxLength={NOTES_MAX} {...register('notes')} error={errors.notes?.message} />
        </div>

        <dl className={styles.totals} aria-label="Totales" aria-live="polite">
          <div><dt>Subtotal bruto</dt><dd>{formatMoney(totals.subtotal)}</dd></div>
          <div><dt>Descuento</dt><dd>{formatMoney(totals.discount)}</dd></div>
          <div><dt>ITBIS</dt><dd>{formatMoney(totals.itbis)}</dd></div>
          {usedTaxes(taxes).map(({ name, label }) => <div key={name}><dt>{label}</dt><dd>{formatMoney(taxes[name])}</dd></div>)}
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
    </FormProvider>
  )
}
