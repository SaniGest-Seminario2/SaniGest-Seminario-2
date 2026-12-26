import { Controller, useWatch, type Control } from 'react-hook-form'
import { fromCents, percentOf, toCents } from '@/shared/lib/decimal'
import { formatMoney } from '@/shared/lib/money'
import { CheckboxField, MoneyInput } from '@/shared/ui'
import { ADDED_TAXES, type AddedTaxesFormValues } from './model/addedTaxes'

type Props = {
  control: Control<{ taxes: AddedTaxesFormValues }>
  label: string
  /** Importe sin ITBIS, para sugerir la propina. */
  net: string
  /** Rejilla del formulario. */
  className: string
}

/** Propina legal, selectivo y otros impuestos. Casi ningún documento los trae: quedan plegados. */
export function AddedTaxesFields({ control, label, net, className }: Props) {
  const added = useWatch({ control, name: 'taxes.added' })
  const tipHint = toCents(net) > 0n ? `El 10 % del importe sin ITBIS son ${formatMoney(fromCents(percentOf(toCents(net), '10')))}.` : undefined
  return (
    <>
      <Controller control={control} name="taxes.added" render={({ field: { value, onChange, ...field }, fieldState }) => (
        <CheckboxField label={label} checked={value} {...field} onChange={(event) => onChange(event.target.checked)} error={fieldState.error?.message} />
      )} />
      {added && (
        <div className={className}>
          {ADDED_TAXES.map(({ name, label: taxLabel }) => (
            <Controller key={name} control={control} name={`taxes.${name}`} render={({ field, fieldState }) => (
              <MoneyInput label={`${taxLabel} (RD$)`} showPrefix={false} {...field} hint={name === 'legalTip' ? tipHint : undefined}
                error={fieldState.error?.message} />
            )} />
          ))}
        </div>
      )}
    </>
  )
}
