import { zodResolver } from '@hookform/resolvers/zod'
import { useMemo, useState, type ReactNode } from 'react'
import {
  Controller, useFieldArray, useForm, useWatch, type Control, type Resolver, type UseFormSetError, type UseFormSetValue,
} from 'react-hook-form'
import { WarehouseField } from '@/components/warehouses/WarehouseField'
import { useDocumentDefaults } from '@/hooks/company-settings/useDocumentDefaults'
import { FormNotice } from '@/components/common/FormNotice'
import { ProductPicker } from '@/components/products/ProductPicker'
import { UnitSelect } from '@/components/products/UnitSelect'
import { OWN_UNIT_FACTOR, priceOfUnit } from '@/services/products/units'
import { SupplierPicker } from '@/components/suppliers/SupplierPicker'
import { CashPaymentFields } from '@/components/shared-ledger/CashPaymentFields'
import type { CashPaymentValues } from '@/services/shared-ledger/cashPayment'
import type { WithholdingValues } from '@/services/shared-ledger/withholding'
import { WithholdingFields } from '@/components/shared-ledger/WithholdingFields'
import { usePayablesAccess } from '@/hooks/access/payablesAccess'
import { useGetSupplierQuery } from '@/apis/suppliers/suppliersApi'
import { useSuppliersAccess } from '@/hooks/access/suppliersAccess'
import { UnsavedChangesDialog } from '@/components/common/UnsavedChangesDialog'
import { useSingleSubmit } from '@/hooks/common/useSingleSubmit'
import { formatMoney } from '@/shared/lib/money'
import {
  Alert, Button, ConfirmDialog, MoneyInput, Panel, SelectField, TextAreaField, TextField,
} from '@/components/ui'
import { defaultCostType, NATURE_LABELS, NATURES } from '@/services/purchases/costType'
import { addDays, todayIso, toPurchaseFormValues, trimPercent } from '@/services/purchases/purchaseMappers'
import {
  CONCEPT_MAX, emptyLine, INVOICE_MAX, lineHasData, MAX_LINES, NOTES_MAX, purchaseFormDefaults, purchaseSchema, registrationIssues, typeDefaults, TYPE_FIELDS,
  withholdableOf, type PurchaseFormOutput, type PurchaseFormValues,
} from '@/schemas/purchases'
import { ADDED_TAXES, withTaxes } from '@/services/shared-ledger/addedTaxes'
import { translator } from '@/shared/i18n'
import { taxesOf } from '@/services/purchases/purchaseTaxes'
import { calculateExpense, calculateLine, subtractMoney, sumAmounts } from '@/services/purchases/purchaseTotals'
import {
  ASSET_CATEGORIES, ASSET_CATEGORY_LABELS, COST_TYPE_LABELS, COST_TYPES, EXPENSE_CATEGORIES, EXPENSE_CATEGORY_LABELS,
  PAYMENT_CONDITION_LABELS, PAYMENT_CONDITIONS, PURCHASE_TYPE_OPTION_LABELS, RECEIPT_TYPE_LABELS, RECEIPT_TYPES, RECEPTION_STATUS_LABELS,
  REGISTRABLE_RECEPTIONS, type ExpenseCategory, type PurchaseDetail, type PurchaseStatus,
} from '@/types/purchases'
import { PURCHASE_TYPES, type PurchaseType } from '@/types/documents'
import styles from './PurchaseForm.module.css'
import { receivedToForm } from '@/services/purchases/toPurchaseForm'
import type { ReceivedInvoice } from '@/types/receivedInvoices'
import { TaxesFields } from './TaxesFields'
import { CREDIT_NOTICE, CASH_NOTICE, NCF_HINT, COST_TYPE_HINT, RECEPTION_HINT, WITHHOLDING_HINT } from '@/constants/purchases'

const t = translator('purchases')
const common = translator('common')
const doc = translator('documents')
const inventory = translator('inventory')

const options = <T extends string>(values: readonly T[], labels: Readonly<Record<T, string>>) =>
  values.map((value) => ({ value, label: labels[value] }))
const PENDING_NOTICE = t('pendingNotice')

export type PurchaseSubmit = { values: PurchaseFormOutput; status: PurchaseStatus }

type PurchaseFormProps = {
  companyId: number
  /** Draft being edited; without it, it is a creation. */
  draft?: PurchaseDetail
  /** Received electronic invoice the creation comes from. */
  received?: ReceivedInvoice
  /** Warehouse the goods are arriving at: the creation starts as already received there. */
  arrivingAt?: string
  /** Saves and resolves its errors: the field ones with `setError` and the general ones in `notice`. */
  onSubmit: (submit: PurchaseSubmit, setError: UseFormSetError<PurchaseFormValues>) => Promise<void>
  /** Leaves the form; if there are changes, `UnsavedChangesDialog` asks for confirmation. */
  onCancel: () => void
  notice?: ReactNode
  /** Types the user can save (permissions per type); the rest is not offered. */
  allowedTypes: readonly PurchaseType[]
}

/** `#editor-compra` of the mockup, without the attachment: creation and edit of drafts. */
export function PurchaseForm({ companyId, draft, received, arrivingAt, onSubmit, onCancel, notice, allowedTypes }: PurchaseFormProps) {
  const defaults = useDocumentDefaults(companyId)
  const { itbisRate, creditTermDays, quantityDecimals } = defaults
  // They are set on opening: settings that arrive later do not change what is already on screen.
  const [initialValues] = useState(() => (draft
    ? toPurchaseFormValues(draft, itbisRate)
    : received ? receivedToForm(received, allowedTypes[0], itbisRate)
      : {
        ...purchaseFormDefaults({ documentDate: todayIso(), itbisRate, type: allowedTypes[0] }),
        ...(arrivingAt && { type: 'PURCHASE' as const, warehouseId: arrivingAt, receptionStatus: 'COMPLETE' as const }),
      }))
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

  // The withholding rates are read by whoever can see Cuentas por pagar.
  const { canRead: canWithhold } = usePayablesAccess()
  const { canRead: canReadSuppliers } = useSuppliersAccess()
  const bases = withholdableOf({ type, nature, servicesAmount, lines: watchedLines, expense })
  const supplier = useGetSupplierQuery({ companyId, id: supplierId }, { skip: !withholds || isCredit || !canReadSuppliers || supplierId === '' }).currentData

  // Rates: the general one from the settings, 16% and exempt; and the one of a draft saved with other settings.
  const rates = [...new Set([itbisRate, '16.00', '0.00', ...initialValues.lines.map((line) => line.itbisRate), initialValues.expense.itbisRate])]
  const rateOptions = rates.map((rate) => ({ value: rate, label: /^0+(?:\.0+)?$/.test(rate) ? t('noItbis') : `${trimPercent(rate)}%` }))

  function applyType(next: PurchaseType) {
    const reset = received ? receivedToForm(received, next, itbisRate) : typeDefaults(itbisRate, next)
    setValue('type', next, { shouldDirty: true })
    lines.replace(reset.lines)
    for (const field of TYPE_FIELDS) {
      if (field !== 'lines') setValue(field, reset[field], { shouldDirty: true })
    }
    clearErrors(TYPE_FIELDS)
  }

  /** The expense type follows the category as long as it is one of the suggested ones; one chosen by hand is not touched. */
  function changeExpenseCategory(next: ExpenseCategory) {
    const proposed = EXPENSE_CATEGORIES.map((category) => defaultCostType('EXPENSE', category))
    if (proposed.includes(getValues('costType'))) setValue('costType', defaultCostType('EXPENSE', next), { shouldDirty: true })
  }

  /** Changing the type discards what belonged to the previous one; if there were already items, confirmation is requested. */
  function changeType(next: PurchaseType) {
    if (next === type) return
    const current = getValues()
    // What the received invoice carries is loaded again: only the chosen products are lost.
    const hasData = received ? current.lines.some((line) => line.productId !== '') : current.type === 'EXPENSE'
      ? current.expense.concept.trim() !== '' || current.expense.amount !== '0.00'
      : current.lines.some(lineHasData)
    if (hasData) setPendingType(next)
    else applyType(next)
  }

  /** With credit the due date is proposed: document date + the term from the settings. */
  function changePaymentCondition(next: string) {
    if (next !== 'CREDIT' || getValues('dueDate') !== '') return
    const documentDate = getValues('documentDate')
    if (/^\d{4}-\d{2}-\d{2}$/.test(documentDate)) setValue('dueDate', addDays(documentDate, creditTermDays), { shouldDirty: true })
  }

  /** The cost follows the unit while it is the catalog's; one typed by hand, or of a received invoice, is already that of the unit. */
  function changeUnit(index: number, unit: string, unitFactor: string, ownCost: string | null) {
    const line = getValues(`lines.${index}`)
    if (!received && ownCost !== null && line.unitCost === priceOfUnit(ownCost, line.unitFactor)) {
      setValue(`lines.${index}.unitCost`, priceOfUnit(ownCost, unitFactor), { shouldDirty: true })
    }
    setValue(`lines.${index}.unit`, unit, { shouldDirty: true })
    setValue(`lines.${index}.unitFactor`, unitFactor, { shouldDirty: true })
    clearErrors(`lines.${index}.unit`)
  }

  async function save(values: PurchaseFormOutput, status: PurchaseStatus) {
    setSavingAs(status)
    try {
      await send({ values, status })
    } finally {
      setSavingAs(null)
    }
  }

  /** A draft can be left incomplete; a registered document cannot. */
  function reviewPurchase(values: PurchaseFormOutput) {
    const issues = registrationIssues(values, todayIso())
    issues.forEach(({ path, message }, index) => setError(path, { message }, { shouldFocus: index === 0 }))
    if (issues.length === 0) setToRegister(values)
  }

  // An expense or an asset may have goods, services or both: the 606 asks for them separately.
  const natureFields = (
    <>
      <SelectField label={t('natureLabel')} required options={options(NATURES, NATURE_LABELS)} {...register('nature')} error={errors.nature?.message} />
      {nature === 'BOTH' && (
        <Controller control={control} name="servicesAmount" render={({ field }) => (
          <MoneyInput label={t('servicesPart')} required showPrefix={false} {...field}
            hint={t('servicesPartHint')} error={errors.servicesAmount?.message} />
        )} />
      )}
    </>
  )
  const linesError = errors.lines?.root?.message ?? errors.lines?.message
  return (
    <Panel className={styles.panel}>
      <FormNotice>{notice}</FormNotice>
      {/* Enter or "Registrar operación" ask for confirmation; "Guardar borrador" saves directly. */}
      <form onSubmit={(event) => void handleSubmit(reviewPurchase)(event)} noValidate>
        <h2>{draft ? t('editDraft', { number: draft.number }) : t('newOperation')}</h2>

        <h3>{doc('generalInfo')}</h3>
        <div className={styles.grid}>
          <SelectField label={t('operationType')} required options={options(PURCHASE_TYPES.filter((value) => value === type || allowedTypes.includes(value)), PURCHASE_TYPE_OPTION_LABELS)} value={type}
            onChange={(event) => changeType(event.target.value as PurchaseType)} error={errors.type?.message} />
          <Controller control={control} name="supplierId" render={({ field }) => (
            <SupplierPicker companyId={companyId} label={doc('supplier')} emptyLabel={t('selectSupplier')} required
              currentName={draft?.supplierName ?? null} {...field} error={errors.supplierId?.message} />
          )} />
          <TextField label={doc('documentDate')} type="date" required {...register('documentDate')} error={errors.documentDate?.message} />
          <TextField label={doc('supplierInvoice')} placeholder={t('supplierInvoicePlaceholder')} autoComplete="off" maxLength={INVOICE_MAX} {...register('supplierInvoiceNumber')}
            error={errors.supplierInvoiceNumber?.message} />
          <SelectField label={doc('receiptType')} required options={options(RECEIPT_TYPES, RECEIPT_TYPE_LABELS)} {...register('receiptType')}
            error={errors.receiptType?.message} />
          <TextField label={doc('ncfLabel')} autoComplete="off" disabled={receiptType === 'OTRO'} required={receiptType !== 'OTRO'}
            readOnly={received !== undefined} placeholder="B0100000001" hint={receiptType === 'OTRO' || received ? undefined : NCF_HINT} {...register('ncf')} error={receiptType === 'OTRO' ? undefined : errors.ncf?.message} />
          <SelectField label={t('costType')} required hint={COST_TYPE_HINT} options={options(COST_TYPES, COST_TYPE_LABELS)} {...register('costType')}
            error={errors.costType?.message} />
          <SelectField label={doc('paymentCondition')} required options={options(PAYMENT_CONDITIONS, PAYMENT_CONDITION_LABELS)}
            {...register('paymentCondition', { onChange: (event: { target: { value: string } }) => changePaymentCondition(event.target.value) })}
            error={errors.paymentCondition?.message} />
          {isCredit && (
            <TextField label={doc('due')} type="date" required {...register('dueDate')} error={errors.dueDate?.message} />
          )}
          {!isCredit && (
            <CashPaymentFields control={control as unknown as Control<CashPaymentValues>}
              setValue={setValue as unknown as UseFormSetValue<CashPaymentValues>} />
          )}
        </div>

        {isExpense ? (
          <section>
            <h3 className={styles.section}>{t('expenseDetail')}</h3>
            <div className={styles.grid}>
              <SelectField label={common('category')} required options={options(EXPENSE_CATEGORIES, EXPENSE_CATEGORY_LABELS)}
                {...register('expense.category', { onChange: (event: { target: { value: string } }) => changeExpenseCategory(event.target.value as ExpenseCategory) })}
                error={errors.expense?.category?.message} />
              <TextField label={doc('concept')} placeholder={t('conceptPlaceholder')} required autoComplete="off" maxLength={CONCEPT_MAX} {...register('expense.concept')}
                error={errors.expense?.concept?.message} />
              <Controller control={control} name="expense.amount" render={({ field }) => (
                <MoneyInput label={t('netAmount')} required showPrefix={false} {...field} error={errors.expense?.amount?.message} />
              )} />
              <SelectField label="ITBIS" required options={rateOptions} {...register('expense.itbisRate')} error={errors.expense?.itbisRate?.message} />
              {natureFields}
            </div>
          </section>
        ) : (
          <section>
            <div className={styles.sectionHeader}>
              <h3>{isAsset ? t('assetDetail') : t('productsBought')}</h3>
              <Button variant="secondary" disabled={lines.fields.length >= MAX_LINES}
                onClick={() => lines.append(emptyLine(itbisRate))}>
                {t('addItem')}
              </Button>
            </div>
            {lines.fields.map((item, index) => {
              const lineErrors = errors.lines?.[index]
              return (
                <div key={item.id} className={styles.line} role="group" aria-label={t('itemNumber', { number: index + 1 })}>
                  <div className={styles.sectionHeader}>
                    <strong>{t('itemNumber', { number: index + 1 })}</strong>
                    <Button variant="secondary" onClick={() => lines.remove(index)}>{common('delete')}</Button>
                  </div>
                  {received && !isAsset && watchedLines[index]?.description && (
                    <p className={styles.hint}>{t('onInvoice', { description: watchedLines[index].description })}</p>
                  )}
                  <div className={styles.grid}>
                    {isAsset
                      ? <TextField label={t('assetDescription')} placeholder={t('assetPlaceholder')} required autoComplete="off" {...register(`lines.${index}.description`)}
                          error={lineErrors?.description?.message} />
                      : <Controller control={control} name={`lines.${index}.productId`} render={({ field }) => (
                          <ProductPicker companyId={companyId} types={['PRODUCT']} currentName={draft?.lines[index]?.productName ?? null} {...field}
                            error={lineErrors?.productId?.message}
                            onChange={(id, product) => {
                              field.onChange(id)
                              setValue(`lines.${index}.unit`, '', { shouldDirty: true })
                              setValue(`lines.${index}.unitFactor`, OWN_UNIT_FACTOR, { shouldDirty: true })
                              // Its cost is proposed if the catalog carries it; if not, 0. A received invoice already carries its
                              // own.
                              if (product && !received) setValue(`lines.${index}.unitCost`, product.cost ?? '0.00', { shouldDirty: true })
                            }} />
                        )} />}
                    <TextField label={doc('quantity')} placeholder={t('quantityPlaceholder')} required inputMode="decimal" autoComplete="off" {...register(`lines.${index}.quantity`)}
                      error={lineErrors?.quantity?.message} />
                    {!isAsset && (
                      <UnitSelect companyId={companyId} productId={watchedLines[index]?.productId ?? ''} use="forPurchase" value={watchedLines[index]?.unit ?? ''}
                        factor={watchedLines[index]?.unitFactor} error={lineErrors?.unit?.message} onChange={(unit, factor, product) => changeUnit(index, unit, factor, product.cost)} />
                    )}
                    <Controller control={control} name={`lines.${index}.unitCost`} render={({ field }) => (
                      <MoneyInput label={t('unitCostField')} required showPrefix={false} {...field} error={lineErrors?.unitCost?.message} />
                    )} />
                    <TextField label={t('discountField')} placeholder={t('discountPlaceholder')} inputMode="decimal" autoComplete="off" {...register(`lines.${index}.discountPercent`)}
                      error={lineErrors?.discountPercent?.message} />
                    <SelectField label="ITBIS" required options={rateOptions} {...register(`lines.${index}.itbisRate`)}
                      error={lineErrors?.itbisRate?.message} />
                  </div>
                  <p className={styles.lineTotal}>{t('itemTotal')} <output>{formatMoney(lineAmounts[index]?.total ?? '0.00')}</output></p>
                </div>
              )
            })}
            {linesError && <p className={styles.error} role="alert">{linesError}</p>}
            {isAsset ? (
              <div className={styles.grid}>
                <SelectField label={t('assetCategory')} required options={options(ASSET_CATEGORIES, ASSET_CATEGORY_LABELS)}
                  {...register('assetCategory')} error={errors.assetCategory?.message} />
                {natureFields}
              </div>
            ) : (
              <div className={styles.grid}>
                <SelectField label={t('reception')} required options={options(REGISTRABLE_RECEPTIONS, RECEPTION_STATUS_LABELS)}
                  hint={RECEPTION_HINT} {...register('receptionStatus')} error={errors.receptionStatus?.message} />
                <Controller control={control} name="warehouseId" render={({ field }) => (
                  <WarehouseField companyId={companyId} label={inventory('goodsTo')} value={field.value} onChange={field.onChange} error={errors.warehouseId?.message} />
                )} />
              </div>
            )}
          </section>
        )}

        <h3 className={styles.section}>{t('otherTaxesAndTip')}</h3>
        <TaxesFields control={control as unknown as Control<PurchaseFormValues>} net={subtractMoney(totals.subtotal, totals.discount)} />

        {!isCredit && canWithhold && (
          <>
            <h3 className={styles.section}>{t('withholdings')}</h3>
            <WithholdingFields control={control as unknown as Control<WithholdingValues>}
              setValue={setValue as unknown as UseFormSetValue<WithholdingValues>} date={documentDate} amount={totals.total} proposed={bases}
              available={bases} supplierTaxId={supplier?.taxId ?? null} ncf={receiptType === 'OTRO' ? null : ncf} hint={WITHHOLDING_HINT} />
          </>
        )}

        <h3 className={styles.section}>{t('documentation')}</h3>
        <div className={styles.notes}>
          <TextAreaField label={doc('remarks')} placeholder={t('notesPlaceholder')} rows={3} maxLength={NOTES_MAX} {...register('notes')} error={errors.notes?.message} />
        </div>

        <dl className={styles.totals} aria-label={doc('totals')}>
          <div><dt>{doc('subtotal')}</dt><dd><output>{formatMoney(totals.subtotal)}</output></dd></div>
          <div><dt>{doc('discounts')}</dt><dd><output>{formatMoney(totals.discount)}</output></dd></div>
          <div><dt>ITBIS</dt><dd><output>{formatMoney(totals.itbis)}</output></dd></div>
          {taxesValues.added && ADDED_TAXES.map(({ name, label }) => <div key={name}><dt>{label}</dt><dd><output>{formatMoney(taxes[name])}</output></dd></div>)}
          <div className={styles.total}><dt>{doc('total')}</dt><dd><output>{formatMoney(totals.total)}</output></dd></div>
        </dl>
        {received && totals.total !== received.total && (
          <Alert variant="info">{t('receivedMismatch', { total: formatMoney(received.total) })}</Alert>
        )}
        <p className={styles.notice}>{isCredit ? CREDIT_NOTICE : CASH_NOTICE}</p>
        <p className={styles.hint}>{t('previewNote')}</p>

        <div className={styles.actions}>
          <Button variant="secondary" onClick={onCancel} disabled={saving}>{common('cancel')}</Button>
          <Button variant="secondary" disabled={saving} loading={savingAs === 'DRAFT'} loadingText={common('saving')}
            onClick={() => void handleSubmit((values) => save(values, 'DRAFT'))()}>
            {t('saveDraft')}
          </Button>
          <Button type="submit" disabled={saving} loading={savingAs === 'REGISTERED'} loadingText={common('recording')}>{t('registerOperation')}</Button>
        </div>
      </form>

      <ConfirmDialog open={toRegister !== null} title={t('confirmRegister')} confirmLabel={t('registerOperation')}
        loading={saving}
        description={<>
          <p>{t('registerWarning')}</p>
          {toRegister?.type === 'PURCHASE' && toRegister.receptionStatus === 'PENDING' && <p>{PENDING_NOTICE}</p>}
        </>}
        onConfirm={() => {
          const values = toRegister
          setToRegister(null)
          if (values) void save(values, 'REGISTERED')
        }}
        onCancel={() => setToRegister(null)} />
      <ConfirmDialog open={pendingType !== null} title={t('confirmType')} danger confirmLabel={t('changeAndDiscard')}
        cancelLabel={t('keepType')} description={<p>{t('typeWarning')}</p>}
        onConfirm={() => {
          if (pendingType) applyType(pendingType)
          setPendingType(null)
        }}
        onCancel={() => setPendingType(null)} />
      <UnsavedChangesDialog when={isDirty} />
    </Panel>
  )
}
