import { Controller, useWatch, type Control } from 'react-hook-form'
import { translator } from '@/shared/i18n'
import { fromCents, percentOf, toCents } from '@/shared/lib/decimal'
import { formatMoney } from '@/shared/lib/money'
import { CheckboxField, MoneyInput } from '@/components/ui'
import { ADDED_TAXES, type AddedTaxesFormValues } from '@/services/shared-ledger/addedTaxes'

const doc = translator('documents')

type Props = {
  control: Control<{ taxes: AddedTaxesFormValues }>
  label: string
  /** Amount without ITBIS, to suggest the tip. */
  net: string
  /** The form's grid. */
  className: string
}

/** Legal tip, selective tax and other taxes. Almost no document carries them: they stay collapsed. */
export function AddedTaxesFields({ control, label, net, className }: Props) {
  const added = useWatch({ control, name: 'taxes.added' })
  const tipHint = toCents(net) > 0n ? doc('tipHint', { amount: formatMoney(fromCents(percentOf(toCents(net), '10'))) }) : undefined
  return (
    <>
      <Controller control={control} name="taxes.added" render={({ field: { value, onChange, ...field }, fieldState }) => (
        <CheckboxField label={label} checked={value} {...field} onChange={(event) => onChange(event.target.checked)} error={fieldState.error?.message} />
      )} />
      {added && (
        <div className={className}>
          {ADDED_TAXES.map(({ name, label: taxLabel }) => (
            <Controller key={name} control={control} name={`taxes.${name}`} render={({ field, fieldState }) => (
              <MoneyInput label={doc('taxField', { tax: taxLabel })} showPrefix={false} {...field} hint={name === 'legalTip' ? tipHint : undefined}
                error={fieldState.error?.message} />
            )} />
          ))}
        </div>
      )}
    </>
  )
}
