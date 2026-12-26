import { zodResolver } from '@hookform/resolvers/zod'
import { useMemo, useState, type ReactNode } from 'react'
import { Controller, FormProvider, useForm, useWatch, type Resolver, type UseFormSetError } from 'react-hook-form'
import { creditTermOptions } from '@/features/company-settings/model/options'
import { useDocumentDefaults } from '@/features/company-settings/model/useDocumentDefaults'
import { CustomerPicker } from '@/features/customers/CustomerPicker'
import { InactiveCustomerNote } from '@/features/invoices/InactiveNotes'
import styles from '@/features/invoices/InvoiceForm.module.css'
import { previewLine, previewTotals } from '@/features/invoices/model/mappers'
import { NOTES_MAX } from '@/features/invoices/model/schemas'
import type { StockByProduct } from '@/features/invoices/model/stock'
import { INCOME_TYPE_HINT, INCOME_TYPE_OPTIONS, PAYMENT_CONDITION_LABELS, PAYMENT_CONDITIONS } from '@/features/invoices/model/types'
import { SaleLinesFields } from '@/features/invoices/SaleLinesFields'
import { FormNotice } from '@/shared/components/FormNotice'
import { UnsavedChangesDialog } from '@/shared/components/UnsavedChangesDialog'
import { useSingleSubmit } from '@/shared/hooks/useSingleSubmit'
import { todayIso } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import { Button, Panel, SelectField, TextAreaField, TextField } from '@/shared/ui'
import { recurringSchema, toRecurringFormValues, type RecurringFormOutput, type RecurringFormValues } from './model/form'
import { FREQUENCIES, FREQUENCY_LABELS, type RecurringDetail } from './model/types'

export const PRICES_NOTE = 'Al guardar se toman los precios actuales del catálogo. Se mantienen en cada factura hasta que vuelvas a editarla.'
const NEXT_DATE_HINT = 'Las siguientes se crean el mismo día del mes, o el último si el mes es más corto.'
const END_DATE_HINT = 'Déjala vacía si no tiene fin.'

type Props = {
  companyId: number
  /** La que se edita; sin ella, es un alta. */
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
            <h2>{recurring ? 'Editar factura recurrente' : 'Nueva factura recurrente'}</h2>
          </div>
          <h3>Información general</h3>
          <div className={styles.general}>
            <Controller control={control} name="customerId" render={({ field }) => (
              <CustomerPicker companyId={companyId} currentName={recurring?.customerName ?? null} {...field} error={errors.customerId?.message}
                onChange={(id) => field.onChange(id)} />
            )} />
            {recurring && customerId === recurring.customerId && (
              <InactiveCustomerNote companyId={companyId} id={recurring.customerId} name={recurring.customerName} />
            )}
            <SelectField label="Frecuencia" required options={FREQUENCIES.map((value) => ({ value, label: FREQUENCY_LABELS[value] }))}
              {...register('frequency')} error={errors.frequency?.message} />
            <TextField label="Próxima factura" type="date" required min={todayIso()} hint={NEXT_DATE_HINT} {...register('nextDate')}
              error={errors.nextDate?.message} />
            <TextField label="Fecha de fin" type="date" min={nextDate || todayIso()} hint={END_DATE_HINT} {...register('endDate')}
              error={errors.endDate?.message} />
            <SelectField label="Condición de pago" required options={PAYMENT_CONDITIONS.map((value) => ({ value, label: PAYMENT_CONDITION_LABELS[value] }))}
              {...register('paymentCondition')} error={errors.paymentCondition?.message} />
            {paymentCondition === 'CREDIT' && (
              <SelectField label="Días para pagar" required options={creditTermOptions(Number(initialValues.creditDays))} {...register('creditDays')}
                error={errors.creditDays?.message} />
            )}
            <SelectField label="Tipo de ingreso" required options={INCOME_TYPE_OPTIONS} hint={INCOME_TYPE_HINT} {...register('incomeType')}
              error={errors.incomeType?.message} />
          </div>

          <SaleLinesFields companyId={companyId} itbisRate={itbisRate} savedLines={recurring?.lines} amounts={lines.map(previewLine)}
            stocks={stocks} onStocks={setStocks} />

          <div className={styles.notes}>
            <TextAreaField label="Observaciones" placeholder="Aparecen en cada factura. Ej.: Alquiler del local 2..." rows={3} maxLength={NOTES_MAX}
              {...register('notes')} error={errors.notes?.message} />
          </div>

          <dl className={styles.totals} aria-label="Totales" aria-live="polite">
            <div><dt>Subtotal bruto</dt><dd>{formatMoney(totals.subtotal)}</dd></div>
            <div><dt>Descuento</dt><dd>{formatMoney(totals.discount)}</dd></div>
            <div><dt>ITBIS</dt><dd>{formatMoney(totals.itbis)}</dd></div>
            <div className={styles.total}><dt>Total de cada factura</dt><dd>{formatMoney(totals.total)}</dd></div>
          </dl>
          <p className={styles.note}>{PRICES_NOTE}</p>

          <div className={styles.actions}>
            <Button variant="secondary" onClick={onCancel} disabled={saving}>Cancelar</Button>
            <Button type="submit" loading={saving} loadingText="Guardando…">Guardar</Button>
          </div>
        </form>
        <UnsavedChangesDialog when={isDirty} />
      </Panel>
    </FormProvider>
  )
}
