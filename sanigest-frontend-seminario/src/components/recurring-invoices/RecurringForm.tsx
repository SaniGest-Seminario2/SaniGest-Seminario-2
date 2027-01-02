import { zodResolver } from '@hookform/resolvers/zod'
import { useMemo, useState, type ReactNode } from 'react'
import { Controller, FormProvider, useForm, useWatch, type Resolver, type UseFormSetError } from 'react-hook-form'
import { creditTermOptions } from '@/services/company-settings/settingsOptions'
import { useDocumentDefaults } from '@/hooks/company-settings/useDocumentDefaults'
import { CustomerPicker } from '@/components/customers/CustomerPicker'
import { InactiveCustomerNote } from '@/components/invoices/InactiveNotes'
import styles from '@/components/invoices/InvoiceForm.module.css'
import { previewLine, previewTotals } from '@/services/invoices/invoiceMappers'
import { NOTES_MAX } from '@/schemas/invoices'
import type { StockByProduct } from '@/services/invoices/stockAvailability'
import { INCOME_TYPE_HINT, INCOME_TYPE_OPTIONS } from '@/types/invoices'
import { PAYMENT_CONDITION_LABELS, PAYMENT_CONDITIONS } from '@/types/documents'
import { SaleLinesFields } from '@/components/invoices/SaleLinesFields'
import { FormNotice } from '@/components/common/FormNotice'
import { UnsavedChangesDialog } from '@/components/common/UnsavedChangesDialog'
import { useSingleSubmit } from '@/hooks/common/useSingleSubmit'
import { translator } from '@/shared/i18n'
import { todayIso } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import { Button, Panel, SelectField, TextAreaField, TextField } from '@/components/ui'
import { recurringSchema, toRecurringFormValues, type RecurringFormOutput, type RecurringFormValues } from '@/services/recurring-invoices/recurringInvoiceForm'
import { FREQUENCIES, FREQUENCY_LABELS, type RecurringDetail } from '@/types/recurringInvoices'
import { PRICES_NOTE } from '@/constants/recurringInvoices'

const t = translator('recurring')
const common = translator('common')
const doc = translator('documents')
const NEXT_DATE_HINT = t('nextDateHint')
const END_DATE_HINT = t('endDateHint')

type Props = {
  companyId: number
  /** The one being edited; without it, it is a creation. */
  recurring?: RecurringDetail
  onSubmit: (values: RecurringFormOutput, setError: UseFormSetError<RecurringFormValues>) => Promise<void>
  onCancel: () => void
  notice?: ReactNode
}

export function RecurringForm({ companyId, recurring, onSubmit, onCancel, notice }: Props) {
  const { itbisRate, creditTermDays, quantityDecimals } = useDocumentDefaults(companyId)
  const [initialValues] = useState(() => toRecurringFormValues(recurring, itbisRate, creditTermDays))
  const resolver = useMemo(
    () => zodResolver(recurringSchema(quantityDecimals)) as unknown as Resolver<RecurringFormValues, unknown, RecurringFormOutput>,
    [quantityDecimals],
  )
  const form = useForm<RecurringFormValues, unknown, RecurringFormOutput>({ resolver, defaultValues: initialValues })
  const { control, register, handleSubmit, setError, formState: { errors, isDirty } } = form
  const [send, saving] = useSingleSubmit((values: RecurringFormOutput) => onSubmit(values, setError))
  const [stocks, setStocks] = useState<StockByProduct>({})
  const [customerId, lines, nextDate, paymentCondition] = useWatch({ control, name: ['customerId', 'lines', 'nextDate', 'paymentCondition'] })
  const totals = previewTotals(lines)

  return (
    <FormProvider {...form}>
      <Panel className={styles.panel}>
        <FormNotice>{notice}</FormNotice>
        <form onSubmit={(event) => void handleSubmit(send)(event)} noValidate>
          <div className={styles.heading}>
            <h2>{recurring ? t('edit') : t('new')}</h2>
          </div>
          <h3>{doc('generalInfo')}</h3>
          <div className={styles.general}>
            <Controller control={control} name="customerId" render={({ field }) => (
              <CustomerPicker companyId={companyId} currentName={recurring?.customerName ?? null} {...field} error={errors.customerId?.message}
                onChange={(id) => field.onChange(id)} />
            )} />
            {recurring && customerId === recurring.customerId && (
              <InactiveCustomerNote companyId={companyId} id={recurring.customerId} name={recurring.customerName} />
            )}
            <SelectField label={t('frequency')} required options={FREQUENCIES.map((value) => ({ value, label: FREQUENCY_LABELS[value] }))}
              {...register('frequency')} error={errors.frequency?.message} />
            <TextField label={t('nextInvoice')} type="date" required min={todayIso()} hint={NEXT_DATE_HINT} {...register('nextDate')}
              error={errors.nextDate?.message} />
            <TextField label={t('endDate')} type="date" min={nextDate || todayIso()} hint={END_DATE_HINT} {...register('endDate')}
              error={errors.endDate?.message} />
            <SelectField label={doc('paymentCondition')} required options={PAYMENT_CONDITIONS.map((value) => ({ value, label: PAYMENT_CONDITION_LABELS[value] }))}
              {...register('paymentCondition')} error={errors.paymentCondition?.message} />
            {paymentCondition === 'CREDIT' && (
              <SelectField label={t('creditDays')} required options={creditTermOptions(Number(initialValues.creditDays))} {...register('creditDays')}
                error={errors.creditDays?.message} />
            )}
            <SelectField label={doc('incomeType')} required options={INCOME_TYPE_OPTIONS} hint={INCOME_TYPE_HINT} {...register('incomeType')}
              error={errors.incomeType?.message} />
          </div>

          <SaleLinesFields companyId={companyId} customerId={customerId} date={nextDate} itbisRate={itbisRate} savedLines={recurring?.lines}
            amounts={lines.map(previewLine)}
            stocks={stocks} onStocks={setStocks} />

          <div className={styles.notes}>
            <TextAreaField label={doc('remarks')} placeholder={t('remarksPlaceholder')} rows={3} maxLength={NOTES_MAX}
              {...register('notes')} error={errors.notes?.message} />
          </div>

          <dl className={styles.totals} aria-label={doc('totals')} aria-live="polite">
            <div><dt>{doc('grossSubtotal')}</dt><dd>{formatMoney(totals.subtotal)}</dd></div>
            <div><dt>{doc('discount')}</dt><dd>{formatMoney(totals.discount)}</dd></div>
            <div><dt>ITBIS</dt><dd>{formatMoney(totals.itbis)}</dd></div>
            <div className={styles.total}><dt>{t('eachTotal')}</dt><dd>{formatMoney(totals.total)}</dd></div>
          </dl>
          <p className={styles.note}>{PRICES_NOTE}</p>

          <div className={styles.actions}>
            <Button variant="secondary" onClick={onCancel} disabled={saving}>{common('cancel')}</Button>
            <Button type="submit" loading={saving} loadingText={common('saving')}>{common('save')}</Button>
          </div>
        </form>
        <UnsavedChangesDialog when={isDirty} />
      </Panel>
    </FormProvider>
  )
}
