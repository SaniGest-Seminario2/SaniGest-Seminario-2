import { Controller, useWatch, type Control, type UseFormSetValue } from 'react-hook-form'
import { SelectField, TextField } from '@/shared/ui'
import { AccountField } from './AccountField'
import type { CashPaymentValues } from './model/cashPayment'
import { REFERENCE_MAX } from './model/schemas'
import { METHODS_WITH_REFERENCE, PAYMENT_METHOD_LABELS, PAYMENT_METHODS, type PaymentMethod } from './model/types'

const METHOD_OPTIONS = PAYMENT_METHODS.map((value) => ({ value, label: PAYMENT_METHOD_LABELS[value] }))

type Props = {
  /** El formulario de la factura o de la compra, visto solo por estos tres campos. */
  control: Control<CashPaymentValues>
  setValue: UseFormSetValue<CashPaymentValues>
  /** La última cuenta usada con cada medio, para proponerla. */
  preferredAccounts?: Partial<Record<PaymentMethod, string>>
  /** Sin referencia en efectivo: un campo menos en una venta rápida. Quien lo usa no debe enviarla. */
  hideCashReference?: boolean
}

/** Medio de pago, cuenta y referencia de una venta o compra de contado. Van dentro de la cuadrícula del formulario. */
export function CashPaymentFields({ control, setValue, preferredAccounts, hideCashReference = false }: Props) {
  const method = useWatch({ control, name: 'paymentMethod' })
  const needsReference = METHODS_WITH_REFERENCE.includes(method)
  return (
    <>
      <Controller control={control} name="paymentMethod" render={({ field, fieldState }) => (
        <SelectField label="Medio de pago" required options={METHOD_OPTIONS} {...field} error={fieldState.error?.message} />
      )} />
      <Controller control={control} name="paymentAccount" render={({ field, fieldState }) => (
        <AccountField method={method} {...field} error={fieldState.error?.message} preferred={preferredAccounts?.[method]}
          onSuggest={(id) => setValue('paymentAccount', id, { shouldValidate: id !== '' })} />
      )} />
      {!(hideCashReference && method === 'CASH') && <Controller control={control} name="paymentReference" render={({ field, fieldState }) => (
        <TextField label="Referencia del pago" placeholder="Ej.: 000123456" required={needsReference} maxLength={REFERENCE_MAX} autoComplete="off"
          hint={needsReference ? 'Número de la transferencia o del cheque.' : undefined} {...field} error={fieldState.error?.message} />
      )} />}
    </>
  )
}
