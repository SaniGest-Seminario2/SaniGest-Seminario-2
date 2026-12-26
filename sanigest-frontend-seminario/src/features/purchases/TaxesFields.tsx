import { Controller, useWatch, type Control } from 'react-hook-form'
import { fromCents, percentOf, toCents } from '@/shared/lib/decimal'
import { formatMoney } from '@/shared/lib/money'
import { CheckboxField, MoneyInput, SelectField } from '@/shared/ui'
import type { PurchaseFormValues } from './model/schemas'
import { ADDED_TAXES, ITBIS_PARTS, ITBIS_USE_LABELS, ITBIS_USES } from './model/taxes'
import styles from './PurchaseForm.module.css'

export const ADDED_TAXES_LABEL = 'La factura trae propina legal, selectivo u otros impuestos'
export const ITBIS_USE_HINT = 'Al costo, si no puedes deducirlo; proporcional, si vendes con y sin ITBIS. Confirma con tu contador si dudas.'

/** Lo que el 606 pide aparte del ITBIS facturado. Casi ninguna factura lo trae: queda plegado. `net`: importe sin ITBIS. */
export function TaxesFields({ control, net }: { control: Control<PurchaseFormValues>; net: string }) {
  const [added, itbisUse] = useWatch({ control, name: ['taxes.added', 'taxes.itbisUse'] })
  const money = (names: typeof ADDED_TAXES | typeof ITBIS_PARTS, hints: Partial<Record<string, string>> = {}) => names.map(({ name, label }) => (
    <Controller key={name} control={control} name={`taxes.${name}`} render={({ field, fieldState }) => (
      <MoneyInput label={`${label} (RD$)`} showPrefix={false} {...field} hint={hints[name]} error={fieldState.error?.message} />
    )} />
  ))
  return (
    <>
      <Controller control={control} name="taxes.added" render={({ field: { value, onChange, ...field } }) => (
        <CheckboxField label={ADDED_TAXES_LABEL} checked={value} {...field} onChange={(event) => onChange(event.target.checked)} />
      )} />
      {added && (
        <div className={styles.grid}>
          {money(ADDED_TAXES, { legalTip: toCents(net) > 0n ? `El 10 % del importe sin ITBIS son ${formatMoney(fromCents(percentOf(toCents(net), '10')))}.` : undefined })}
        </div>
      )}
      <div className={styles.grid}>
        <Controller control={control} name="taxes.itbisUse" render={({ field, fieldState }) => (
          <SelectField label="Uso del ITBIS" required hint={ITBIS_USE_HINT} options={ITBIS_USES.map((value) => ({ value, label: ITBIS_USE_LABELS[value] }))}
            {...field} error={fieldState.error?.message} />
        )} />
        {itbisUse === 'SPLIT' && money(ITBIS_PARTS)}
      </div>
    </>
  )
}
