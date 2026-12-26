import { Controller, useWatch, type Control } from 'react-hook-form'
import { AddedTaxesFields } from '@/features/shared-ledger/AddedTaxesFields'
import type { AddedTaxesFormValues } from '@/features/shared-ledger/model/addedTaxes'
import { MoneyInput, SelectField } from '@/shared/ui'
import type { PurchaseFormValues } from './model/schemas'
import { ITBIS_PARTS, ITBIS_USE_LABELS, ITBIS_USES } from './model/taxes'
import styles from './PurchaseForm.module.css'

export const ADDED_TAXES_LABEL = 'La factura trae propina legal, selectivo u otros impuestos'
export const ITBIS_USE_HINT = 'Al costo, si no puedes deducirlo; proporcional, si vendes con y sin ITBIS. Confirma con tu contador si dudas.'

/** Lo que el 606 pide aparte del ITBIS facturado. Casi ninguna factura lo trae: queda plegado. `net`: importe sin ITBIS. */
export function TaxesFields({ control, net }: { control: Control<PurchaseFormValues>; net: string }) {
  const itbisUse = useWatch({ control, name: 'taxes.itbisUse' })
  return (
    <>
      <AddedTaxesFields control={control as unknown as Control<{ taxes: AddedTaxesFormValues }>} label={ADDED_TAXES_LABEL} net={net}
        className={styles.grid} />
      <div className={styles.grid}>
        <Controller control={control} name="taxes.itbisUse" render={({ field, fieldState }) => (
          <SelectField label="Uso del ITBIS" required hint={ITBIS_USE_HINT} options={ITBIS_USES.map((value) => ({ value, label: ITBIS_USE_LABELS[value] }))}
            {...field} error={fieldState.error?.message} />
        )} />
        {itbisUse === 'SPLIT' && ITBIS_PARTS.map(({ name, label }) => (
          <Controller key={name} control={control} name={`taxes.${name}`} render={({ field, fieldState }) => (
            <MoneyInput label={`${label} (RD$)`} showPrefix={false} {...field} error={fieldState.error?.message} />
          )} />
        ))}
      </div>
    </>
  )
}
