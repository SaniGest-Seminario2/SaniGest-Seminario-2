import { zodResolver } from '@hookform/resolvers/zod'
import { useMemo, useState, type ReactNode } from 'react'
import { Controller, FormProvider, useForm, useWatch, type Resolver, type UseFormSetError } from 'react-hook-form'
import { useDocumentDefaults } from '@/hooks/company-settings/useDocumentDefaults'
import { CustomerPicker } from '@/components/customers/CustomerPicker'
import { InactiveCustomerNote } from '@/components/invoices/InactiveNotes'
import styles from '@/components/invoices/InvoiceForm.module.css'
import { previewLine, previewTotals } from '@/services/invoices/invoiceMappers'
import { NOTES_MAX } from '@/schemas/invoices'
import type { StockByProduct } from '@/services/invoices/stockAvailability'
import { SaleLinesFields } from '@/components/invoices/SaleLinesFields'
import { FormNotice } from '@/components/common/FormNotice'
import { UnsavedChangesDialog } from '@/components/common/UnsavedChangesDialog'
import { useSingleSubmit } from '@/hooks/common/useSingleSubmit'
import { translator } from '@/shared/i18n'
import { todayIso } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import { Button, Panel, TextAreaField, TextField } from '@/components/ui'
import { quoteSchema, toQuoteFormValues, type QuoteFormOutput, type QuoteFormValues } from '@/services/quotes/quoteForm'
import type { QuoteDetail } from '@/types/quotes'
import { CURRENT_PRICES_NOTE } from '@/constants/quotes'

const t = translator('quotes')
const common = translator('common')
const doc = translator('documents')
const VALIDITY_HINT = t('validityHint')

type Props = {
  companyId: number
  /** Quote being edited; without it, it is a creation. */
  quote?: QuoteDetail
  onSubmit: (values: QuoteFormOutput, setError: UseFormSetError<QuoteFormValues>) => Promise<void>
  onCancel: () => void
  notice?: ReactNode
}

export function QuoteForm({ companyId, quote, onSubmit, onCancel, notice }: Props) {
  const { itbisRate, quantityDecimals } = useDocumentDefaults(companyId)
  const [initialValues] = useState(() => toQuoteFormValues(quote, itbisRate))
  const resolver = useMemo(
    () => zodResolver(quoteSchema(quantityDecimals)) as unknown as Resolver<QuoteFormValues, unknown, QuoteFormOutput>,
    [quantityDecimals],
  )
  const form = useForm<QuoteFormValues, unknown, QuoteFormOutput>({ resolver, defaultValues: initialValues })
  const { control, register, handleSubmit, setError, formState: { errors, isDirty } } = form
  const [send, saving] = useSingleSubmit((values: QuoteFormOutput) => onSubmit(values, setError))
  const [stocks, setStocks] = useState<StockByProduct>({})
  const [customerId, lines] = useWatch({ control, name: ['customerId', 'lines'] })
  const totals = previewTotals(lines)

  return (
    <FormProvider {...form}>
      <Panel className={styles.panel}>
        <FormNotice>{notice}</FormNotice>
        <form onSubmit={(event) => void handleSubmit(send)(event)} noValidate>
          <div className={styles.heading}>
            <h2>{quote ? t('editQuote', { number: quote.number }) : t('newQuote')}</h2>
          </div>
          <h3>{doc('generalInfo')}</h3>
          <div className={styles.general}>
            <Controller control={control} name="customerId" render={({ field }) => (
              <CustomerPicker companyId={companyId} currentName={quote?.customerName ?? null} {...field} error={errors.customerId?.message}
                onChange={(id) => field.onChange(id)} />
            )} />
            {quote && customerId === quote.customerId && (
              <InactiveCustomerNote companyId={companyId} id={quote.customerId} name={quote.customerName} />
            )}
            <TextField label={doc('validUntil')} type="date" required min={todayIso()} hint={VALIDITY_HINT} {...register('validUntil')}
              error={errors.validUntil?.message} />
          </div>

          <SaleLinesFields companyId={companyId} customerId={customerId} date={todayIso()} itbisRate={itbisRate} savedLines={quote?.lines}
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
            <div className={styles.total}><dt>{doc('quoteTotal')}</dt><dd>{formatMoney(totals.total)}</dd></div>
          </dl>
          {quote && <p className={styles.note}>{CURRENT_PRICES_NOTE}</p>}

          <div className={styles.actions}>
            <Button variant="secondary" onClick={onCancel} disabled={saving}>{common('cancel')}</Button>
            <Button type="submit" loading={saving} loadingText={common('saving')}>{t('saveQuote')}</Button>
          </div>
        </form>
        <UnsavedChangesDialog when={isDirty} />
      </Panel>
    </FormProvider>
  )
}
