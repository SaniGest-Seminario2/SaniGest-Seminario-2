import { Controller, useWatch, type Control } from 'react-hook-form'
import { AddedTaxesFields } from '@/components/shared-ledger/AddedTaxesFields'
import type { AddedTaxesFormValues } from '@/services/shared-ledger/addedTaxes'
import { translator } from '@/shared/i18n'
import { MoneyInput, SelectField } from '@/components/ui'
import type { PurchaseFormValues } from '@/schemas/purchases'
import { ITBIS_PARTS, ITBIS_USE_LABELS, ITBIS_USES } from '@/services/purchases/purchaseTaxes'
import styles from './PurchaseForm.module.css'
import { ADDED_TAXES_LABEL, ITBIS_USE_HINT } from '@/constants/purchases'

const t = translator('purchases')
const doc = translator('documents')

/** What the 606 asks for apart from the ITBIS invoiced. Almost no invoice carries it: it stays collapsed. `net`: amount without ITBIS. */
export function TaxesFields({ control, net }: { control: Control<PurchaseFormValues>; net: string }) {
  const itbisUse = useWatch({ control, name: 'taxes.itbisUse' })
  return (
    <>
      <AddedTaxesFields control={control as unknown as Control<{ taxes: AddedTaxesFormValues }>} label={ADDED_TAXES_LABEL} net={net}
        className={styles.grid} />
      <div className={styles.grid}>
        <Controller control={control} name="taxes.itbisUse" render={({ field, fieldState }) => (
          <SelectField label={t('itbisUseLabel')} required hint={ITBIS_USE_HINT} options={ITBIS_USES.map((value) => ({ value, label: ITBIS_USE_LABELS[value] }))}
            {...field} error={fieldState.error?.message} />
        )} />
        {itbisUse === 'SPLIT' && ITBIS_PARTS.map(({ name, label }) => (
          <Controller key={name} control={control} name={`taxes.${name}`} render={({ field, fieldState }) => (
            <MoneyInput label={doc('taxField', { tax: label })} showPrefix={false} {...field} error={fieldState.error?.message} />
          )} />
        ))}
      </div>
    </>
  )
}
