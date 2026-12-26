import { zodResolver } from '@hookform/resolvers/zod'
import { useMemo, useState, type ReactNode } from 'react'
import {
  Controller, useFieldArray, useForm, useWatch, type Control, type Resolver, type UseFormSetError, type UseFormSetValue,
} from 'react-hook-form'
import { useDocumentDefaults } from '@/features/company-settings/model/useDocumentDefaults'
import { FormNotice } from '@/shared/components/FormNotice'
import { ProductPicker } from '@/features/products/ProductPicker'
import { SupplierPicker } from '@/features/products/SupplierPicker'
import { CashPaymentFields } from '@/features/shared-ledger/CashPaymentFields'
import type { CashPaymentValues } from '@/features/shared-ledger/model/cashPayment'
import type { WithholdingValues } from '@/features/shared-ledger/model/withholding'
import { WithholdingFields } from '@/features/shared-ledger/WithholdingFields'
import { usePayablesAccess } from '@/features/payables/model/payablesAccess'
import { useGetSupplierQuery } from '@/features/suppliers/api/suppliersApi'
import { useSuppliersAccess } from '@/features/suppliers/model/suppliersAccess'
import { UnsavedChangesDialog } from '@/shared/components/UnsavedChangesDialog'
import { useSingleSubmit } from '@/shared/hooks/useSingleSubmit'
import { formatMoney } from '@/shared/lib/money'
import {
  Alert, Button, ConfirmDialog, MoneyInput, Panel, SelectField, TextAreaField, TextField,
} from '@/shared/ui'
import { defaultCostType, NATURE_LABELS, NATURES } from './model/costType'
import { addDays, todayIso, toPurchaseFormValues, trimPercent } from './model/mappers'
import {
  CONCEPT_MAX, emptyLine, INVOICE_MAX, lineHasData, MAX_LINES, NOTES_MAX, purchaseFormDefaults, purchaseSchema, registrationIssues, typeDefaults, TYPE_FIELDS,
  WAREHOUSE_MAX, withholdableOf, type PurchaseFormOutput, type PurchaseFormValues,
} from './model/schemas'
import { ADDED_TAXES, withTaxes } from '@/features/shared-ledger/model/addedTaxes'
import { taxesOf } from './model/taxes'
import { calculateExpense, calculateLine, subtractMoney, sumAmounts } from './model/totals'
import {
  ASSET_CATEGORIES, ASSET_CATEGORY_LABELS, COST_TYPE_LABELS, COST_TYPES, EXPENSE_CATEGORIES, EXPENSE_CATEGORY_LABELS, PAYMENT_CONDITION_LABELS,
  PAYMENT_CONDITIONS, PURCHASE_TYPE_OPTION_LABELS, PURCHASE_TYPES, RECEIPT_TYPE_LABELS, RECEIPT_TYPES, RECEPTION_STATUS_LABELS,
  REGISTRABLE_RECEPTIONS, type ExpenseCategory, type PurchaseDetail, type PurchaseStatus, type PurchaseType,
} from './model/types'
import styles from './PurchaseForm.module.css'
import { receivedToForm } from './received/toPurchaseForm'
import type { ReceivedInvoice } from './received/types'
import { TaxesFields } from './TaxesFields'

const options = <T extends string>(values: readonly T[], labels: Readonly<Record<T, string>>) =>
  values.map((value) => ({ value, label: labels[value] }))

export const CREDIT_NOTICE = 'La obligación pendiente se gestionará en Cuentas por pagar.'
export const CASH_NOTICE = 'Al registrarla, el desembolso queda anotado en Ingresos y egresos.'

export const NCF_HINT = 'Obligatorio para registrar; un borrador puede guardarse sin él.'
export const COST_TYPE_HINT = 'El que se declara en el 606. Proponemos el habitual; confirma con tu contador si dudas.'
export const RECEPTION_HINT = 'Si llega por partes, elige pendiente y anota cada entrega en la pestaña Recepciones.'
export const WITHHOLDING_HINT = 'Se aplica al registrar la operación: un borrador no la guarda.'
const PENDING_NOTICE = 'La mercancía queda pendiente: sus existencias se suman al anotar cada entrega en Recepciones.'

export type PurchaseSubmit = { values: PurchaseFormOutput; status: PurchaseStatus }

type PurchaseFormProps = {
  companyId: number
  /** Borrador que se edita; sin él, es un alta. */
  draft?: PurchaseDetail
  /** Factura electrónica recibida de la que sale el alta. */
  received?: ReceivedInvoice
  /** Guarda y resuelve sus errores: los de campo con `setError` y los generales en `notice`. */
  onSubmit: (submit: PurchaseSubmit, setError: UseFormSetError<PurchaseFormValues>) => Promise<void>
  /** Sale del formulario; si hay cambios, `UnsavedChangesDialog` pide confirmación. */
  onCancel: () => void
  notice?: ReactNode
  /** Tipos que el usuario puede guardar (permisos por tipo); el resto no se ofrece. */
  allowedTypes: readonly PurchaseType[]
}

/** `#editor-compra` de la maqueta, sin el adjunto (ver api/contract.md): alta y edición de borradores. */
export function PurchaseForm({ companyId, draft, received, onSubmit, onCancel, notice, allowedTypes }: PurchaseFormProps) {
  const defaults = useDocumentDefaults(companyId)
  const { itbisRate, creditTermDays, quantityDecimals } = defaults
  // Se fijan al abrir: una configuración que llega después no cambia lo que ya se ve.
  const [initialValues] = useState(() => (draft
    ? toPurchaseFormValues(draft, itbisRate)
    : received ? receivedToForm(received, allowedTypes[0], itbisRate)
      : purchaseFormDefaults({ documentDate: todayIso(), itbisRate, type: allowedTypes[0] })))
  const resolver = useMemo(
    () => zodResolver(purchaseSchema(quantityDecimals)) as unknown as Resolver<PurchaseFormValues, unknown, PurchaseFormOutput>,
    [quantityDecimals],
  )
  const {
    control, register, handleSubmit, setError, setValue, getValues, clearErrors, formState: { errors, isDirty },
  } = useForm<PurchaseFormValues, unknown, PurchaseFormOutput>({ resolver, defaultValues: initialValues })
  const lines = useFieldArray({ control, name: 'lines' })
  const [send, saving] = useSingleSubmit((submit: PurchaseSubmit) => onSubmit(submit, setError))
  const [toRegister, setToRegister] = useState<PurchaseFormOutput | null>(null)
  const [pendingType, setPendingType] = useState<PurchaseType | null>(null)
  const [savingAs, setSavingAs] = useState<PurchaseStatus | null>(null)

  const [type, paymentCondition, receiptType, nature, servicesAmount, supplierId, documentDate, ncf, withholds] = useWatch({
    control, name: ['type', 'paymentCondition', 'receiptType', 'nature', 'servicesAmount', 'supplierId', 'documentDate', 'ncf', 'withholds'],
  })
  const watchedLines = useWatch({ control, name: 'lines' })
  const expense = useWatch({ control, name: 'expense' })
  const taxesValues = useWatch({ control, name: 'taxes' })
  const isExpense = type === 'EXPENSE'
  const isAsset = type === 'ASSET'
  const isCredit = paymentCondition === 'CREDIT'

  const lineAmounts = watchedLines.map((line) => calculateLine(line))
  const amounts = isExpense ? calculateExpense(expense) : sumAmounts(lineAmounts)
  const taxes = taxesOf(taxesValues, amounts.itbis)
  const totals = withTaxes(amounts, taxes)

  // Las tasas de retención las lee quien puede ver Cuentas por pagar.
  const { canRead: canWithhold } = usePayablesAccess()
  const { canRead: canReadSuppliers } = useSuppliersAccess()
  const bases = withholdableOf({ type, nature, servicesAmount, lines: watchedLines, expense })
  const supplier = useGetSupplierQuery({ companyId, id: supplierId }, { skip: !withholds || isCredit || !canReadSuppliers || supplierId === '' }).currentData

  // Tasas: la general de la configuración, 16% y exento; y la de un borrador guardado con otra configuración.
  const rates = [...new Set([itbisRate, '16.00', '0.00', ...initialValues.lines.map((l) => l.itbisRate), initialValues.expense.itbisRate])]
  const rateOptions = rates.map((rate) => ({ value: rate, label: /^0+(?:\.0+)?$/.test(rate) ? 'Sin ITBIS' : `${trimPercent(rate)}%` }))

  function applyType(next: PurchaseType) {
    const reset = received ? receivedToForm(received, next, itbisRate) : typeDefaults(itbisRate, next)
    setValue('type', next, { shouldDirty: true })
    lines.replace(reset.lines)
    for (const field of TYPE_FIELDS) {
      if (field !== 'lines') setValue(field, reset[field], { shouldDirty: true })
    }
    clearErrors(TYPE_FIELDS)
  }

  /** El tipo de gasto sigue a la categoría mientras sea uno de los que se proponen; uno elegido a mano no se toca. */
  function changeExpenseCategory(next: ExpenseCategory) {
    const proposed = EXPENSE_CATEGORIES.map((category) => defaultCostType('EXPENSE', category))
    if (proposed.includes(getValues('costType'))) setValue('costType', defaultCostType('EXPENSE', next), { shouldDirty: true })
  }

  /** Cambiar de tipo descarta lo del tipo anterior; si ya había artículos, se pide confirmación. */
  function changeType(next: PurchaseType) {
    if (next === type) return
    const current = getValues()
    // Lo que trae la factura recibida se vuelve a cargar: solo se pierden los productos elegidos.
    const hasData = received ? current.lines.some((line) => line.productId !== '') : current.type === 'EXPENSE'
      ? current.expense.concept.trim() !== '' || current.expense.amount !== '0.00'
      : current.lines.some(lineHasData)
    if (hasData) setPendingType(next)
    else applyType(next)
  }

  /** Con crédito se propone el vencimiento: fecha del documento + plazo de la configuración. */
  function changePaymentCondition(next: string) {
    if (next !== 'CREDIT' || getValues('dueDate') !== '') return
    const documentDate = getValues('documentDate')
    if (/^\d{4}-\d{2}-\d{2}$/.test(documentDate)) setValue('dueDate', addDays(documentDate, creditTermDays), { shouldDirty: true })
  }

  async function save(values: PurchaseFormOutput, status: PurchaseStatus) {
    setSavingAs(status)
    try {
      await send({ values, status })
    } finally {
      setSavingAs(null)
    }
  }

  /** Un borrador puede quedar incompleto; un registro no. */
  function review(values: PurchaseFormOutput) {
    const issues = registrationIssues(values, todayIso())
    issues.forEach(({ path, message }, i) => setError(path, { message }, { shouldFocus: i === 0 }))
    if (issues.length === 0) setToRegister(values)
  }

  // Un gasto o un activo puede llevar bienes, servicios o ambos: el 606 los pide por separado.
  const natureFields = (
    <>
      <SelectField label="Qué se compró" required options={options(NATURES, NATURE_LABELS)} {...register('nature')} error={errors.nature?.message} />
      {nature === 'BOTH' && (
        <Controller control={control} name="servicesAmount" render={({ field }) => (
          <MoneyInput label="Parte de servicios sin ITBIS (RD$)" required showPrefix={false} {...field}
            hint="El resto del importe cuenta como bienes." error={errors.servicesAmount?.message} />
        )} />
      )}
    </>
  )
  const linesError = errors.lines?.root?.message ?? errors.lines?.message
  return (
    <Panel className={styles.panel}>
      <FormNotice>{notice}</FormNotice>
      {/* Enter o "Registrar operación" piden confirmación; "Guardar borrador" guarda directamente. */}
      <form onSubmit={(event) => void handleSubmit(review)(event)} noValidate>
        <h2>{draft ? `Editar borrador ${draft.number}` : 'Registrar compra o gasto'}</h2>

        <h3>Información general</h3>
        <div className={styles.grid}>
          <SelectField label="Tipo de operación" required options={options(PURCHASE_TYPES.filter((t) => t === type || allowedTypes.includes(t)), PURCHASE_TYPE_OPTION_LABELS)} value={type}
            onChange={(event) => changeType(event.target.value as PurchaseType)} error={errors.type?.message} />
          <Controller control={control} name="supplierId" render={({ field }) => (
            <SupplierPicker companyId={companyId} label="Proveedor" emptyLabel="Seleccionar proveedor" required
              currentName={draft?.supplierName ?? null} {...field} error={errors.supplierId?.message} />
          )} />
          <TextField label="Fecha del documento" type="date" required {...register('documentDate')} error={errors.documentDate?.message} />
          <TextField label="Factura del proveedor" placeholder="Ej.: FAC-2401" autoComplete="off" maxLength={INVOICE_MAX} {...register('supplierInvoiceNumber')}
            error={errors.supplierInvoiceNumber?.message} />
          <SelectField label="Tipo de comprobante" required options={options(RECEIPT_TYPES, RECEIPT_TYPE_LABELS)} {...register('receiptType')}
            error={errors.receiptType?.message} />
          <TextField label="NCF o e-NCF" autoComplete="off" disabled={receiptType === 'OTRO'} required={receiptType !== 'OTRO'}
            readOnly={received !== undefined} placeholder="B0100000001" hint={receiptType === 'OTRO' || received ? undefined : NCF_HINT} {...register('ncf')} error={receiptType === 'OTRO' ? undefined : errors.ncf?.message} />
          <SelectField label="Tipo de gasto (DGII)" required hint={COST_TYPE_HINT} options={options(COST_TYPES, COST_TYPE_LABELS)} {...register('costType')}
            error={errors.costType?.message} />
          <SelectField label="Condición de pago" required options={options(PAYMENT_CONDITIONS, PAYMENT_CONDITION_LABELS)}
            {...register('paymentCondition', { onChange: (event: { target: { value: string } }) => changePaymentCondition(event.target.value) })}
            error={errors.paymentCondition?.message} />
          {isCredit && (
            <TextField label="Vencimiento" type="date" required {...register('dueDate')} error={errors.dueDate?.message} />
          )}
          {!isCredit && (
            <CashPaymentFields control={control as unknown as Control<CashPaymentValues>}
              setValue={setValue as unknown as UseFormSetValue<CashPaymentValues>} />
          )}
        </div>

        {isExpense ? (
          <section>
            <h3 className={styles.section}>Detalle del gasto</h3>
            <div className={styles.grid}>
              <SelectField label="Categoría" required options={options(EXPENSE_CATEGORIES, EXPENSE_CATEGORY_LABELS)}
                {...register('expense.category', { onChange: (event: { target: { value: string } }) => changeExpenseCategory(event.target.value as ExpenseCategory) })}
                error={errors.expense?.category?.message} />
              <TextField label="Concepto" placeholder="Ej.: Factura de electricidad de noviembre" required autoComplete="off" maxLength={CONCEPT_MAX} {...register('expense.concept')}
                error={errors.expense?.concept?.message} />
              <Controller control={control} name="expense.amount" render={({ field }) => (
                <MoneyInput label="Importe sin ITBIS (RD$)" required showPrefix={false} {...field} error={errors.expense?.amount?.message} />
              )} />
              <SelectField label="ITBIS" required options={rateOptions} {...register('expense.itbisRate')} error={errors.expense?.itbisRate?.message} />
              {natureFields}
            </div>
          </section>
        ) : (
          <section>
            <div className={styles.sectionHeader}>
              <h3>{isAsset ? 'Detalle de activos' : 'Productos adquiridos'}</h3>
              <Button variant="secondary" disabled={lines.fields.length >= MAX_LINES}
                onClick={() => lines.append(emptyLine(itbisRate))}>
                + Agregar artículo
              </Button>
            </div>
            {lines.fields.map((item, index) => {
              const lineErrors = errors.lines?.[index]
              return (
                <div key={item.id} className={styles.line} role="group" aria-label={`Artículo ${index + 1}`}>
                  <div className={styles.sectionHeader}>
                    <strong>Artículo {index + 1}</strong>
                    <Button variant="secondary" onClick={() => lines.remove(index)}>Eliminar</Button>
                  </div>
                  {received && !isAsset && watchedLines[index]?.description && (
                    <p className={styles.hint}>En la factura: {watchedLines[index].description}</p>
                  )}
                  <div className={styles.grid}>
                    {isAsset
                      ? <TextField label="Descripción del activo" placeholder="Ej.: Computadora portátil 14&quot;" required autoComplete="off" {...register(`lines.${index}.description`)}
                          error={lineErrors?.description?.message} />
                      : <Controller control={control} name={`lines.${index}.productId`} render={({ field }) => (
                          <ProductPicker companyId={companyId} types={['PRODUCT']} currentName={draft?.lines[index]?.productName ?? null} {...field}
                            error={lineErrors?.productId?.message}
                            onChange={(id, product) => {
                              field.onChange(id)
                              // Se propone su costo si el catálogo lo trae; si no, 0. Una factura recibida ya trae el suyo.
                              if (product && !received) setValue(`lines.${index}.unitCost`, product.cost ?? '0.00', { shouldDirty: true })
                            }} />
                        )} />}
                    <TextField label="Cantidad" placeholder="Ej.: 10" required inputMode="decimal" autoComplete="off" {...register(`lines.${index}.quantity`)}
                      error={lineErrors?.quantity?.message} />
                    <Controller control={control} name={`lines.${index}.unitCost`} render={({ field }) => (
                      <MoneyInput label="Costo unitario (RD$)" required showPrefix={false} {...field} error={lineErrors?.unitCost?.message} />
                    )} />
                    <TextField label="Descuento (%)" placeholder="Ej.: 5" inputMode="decimal" autoComplete="off" {...register(`lines.${index}.discountPercent`)}
                      error={lineErrors?.discountPercent?.message} />
                    <SelectField label="ITBIS" required options={rateOptions} {...register(`lines.${index}.itbisRate`)}
                      error={lineErrors?.itbisRate?.message} />
                  </div>
                  <p className={styles.lineTotal}>Total del artículo: <output>{formatMoney(lineAmounts[index]?.total ?? '0.00')}</output></p>
                </div>
              )
            })}
            {linesError && <p className={styles.error} role="alert">{linesError}</p>}
            {isAsset ? (
              <div className={styles.grid}>
                <SelectField label="Categoría del activo" required options={options(ASSET_CATEGORIES, ASSET_CATEGORY_LABELS)}
                  {...register('assetCategory')} error={errors.assetCategory?.message} />
                {natureFields}
              </div>
            ) : (
              <div className={styles.grid}>
                <SelectField label="Recepción" required options={options(REGISTRABLE_RECEPTIONS, RECEPTION_STATUS_LABELS)}
                  hint={RECEPTION_HINT} {...register('receptionStatus')} error={errors.receptionStatus?.message} />
                <TextField label="Almacén" placeholder="Almacén principal" autoComplete="off" maxLength={WAREHOUSE_MAX}
                  {...register('warehouse')} error={errors.warehouse?.message} />
              </div>
            )}
          </section>
        )}

        <h3 className={styles.section}>Otros impuestos y propina</h3>
        <TaxesFields control={control as unknown as Control<PurchaseFormValues>} net={subtractMoney(totals.subtotal, totals.discount)} />

        {!isCredit && canWithhold && (
          <>
            <h3 className={styles.section}>Retenciones</h3>
            <WithholdingFields control={control as unknown as Control<WithholdingValues>}
              setValue={setValue as unknown as UseFormSetValue<WithholdingValues>} date={documentDate} amount={totals.total} proposed={bases}
              available={bases} supplierTaxId={supplier?.taxId ?? null} ncf={receiptType === 'OTRO' ? null : ncf} hint={WITHHOLDING_HINT} />
          </>
        )}

        <h3 className={styles.section}>Documentación</h3>
        <div className={styles.notes}>
          <TextAreaField label="Observaciones" placeholder="Condiciones de entrega, acuerdos o información adicional..." rows={3} maxLength={NOTES_MAX} {...register('notes')} error={errors.notes?.message} />
        </div>

        <dl className={styles.totals} aria-label="Totales">
          <div><dt>Subtotal</dt><dd><output>{formatMoney(totals.subtotal)}</output></dd></div>
          <div><dt>Descuentos</dt><dd><output>{formatMoney(totals.discount)}</output></dd></div>
          <div><dt>ITBIS</dt><dd><output>{formatMoney(totals.itbis)}</output></dd></div>
          {taxesValues.added && ADDED_TAXES.map(({ name, label }) => <div key={name}><dt>{label}</dt><dd><output>{formatMoney(taxes[name])}</output></dd></div>)}
          <div className={styles.total}><dt>Total</dt><dd><output>{formatMoney(totals.total)}</output></dd></div>
        </dl>
        {received && totals.total !== received.total && (
          <Alert variant="info">La factura del proveedor suma {formatMoney(received.total)}. Revisa los importes antes de registrar.</Alert>
        )}
        <p className={styles.notice}>{isCredit ? CREDIT_NOTICE : CASH_NOTICE}</p>
        <p className={styles.hint}>Los importes son una vista previa: los definitivos los calcula el servidor al guardar.</p>

        <div className={styles.actions}>
          <Button variant="secondary" onClick={onCancel} disabled={saving}>Cancelar</Button>
          <Button variant="secondary" disabled={saving} loading={savingAs === 'DRAFT'} loadingText="Guardando…"
            onClick={() => void handleSubmit((values) => save(values, 'DRAFT'))()}>
            Guardar borrador
          </Button>
          <Button type="submit" disabled={saving} loading={savingAs === 'REGISTERED'} loadingText="Registrando…">Registrar operación</Button>
        </div>
      </form>

      <ConfirmDialog open={toRegister !== null} title="¿Registrar la operación?" confirmLabel="Registrar operación"
        loading={saving}
        description={<>
          <p>Una vez registrada no podrá editarse.</p>
          {toRegister?.type === 'PURCHASE' && toRegister.receptionStatus === 'PENDING' && <p>{PENDING_NOTICE}</p>}
        </>}
        onConfirm={() => {
          const values = toRegister
          setToRegister(null)
          if (values) void save(values, 'REGISTERED')
        }}
        onCancel={() => setToRegister(null)} />
      <ConfirmDialog open={pendingType !== null} title="¿Cambiar el tipo de operación?" danger confirmLabel="Cambiar y descartar"
        cancelLabel="Mantener el tipo" description={<p>Se descartarán los artículos o el detalle del gasto que ya cargaste.</p>}
        onConfirm={() => {
          if (pendingType) applyType(pendingType)
          setPendingType(null)
        }}
        onCancel={() => setPendingType(null)} />
      <UnsavedChangesDialog when={isDirty} />
    </Panel>
  )
}
