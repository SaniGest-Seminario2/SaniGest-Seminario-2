import { Controller, useWatch, type Control, type UseFormSetValue } from 'react-hook-form'
import { translator } from '@/shared/i18n'
import { SelectField, TextField } from '@/components/ui'
import { AccountField } from './AccountField'
import type { CashPaymentValues } from '@/services/shared-ledger/cashPayment'
import { REFERENCE_MAX } from '@/schemas/sharedLedger'
import { METHODS_WITH_REFERENCE, PAYMENT_METHOD_LABELS, PAYMENT_METHODS, takesReference, type PaymentMethod } from '@/types/sharedLedger'

const doc = translator('documents')

const METHOD_OPTIONS = PAYMENT_METHODS.map((value) => ({ value, label: PAYMENT_METHOD_LABELS[value] }))

type Props = {
  /** The invoice's or purchase's form, seen only through these three fields. */
  control: Control<CashPaymentValues>
  setValue: UseFormSetValue<CashPaymentValues>
  /** The last account used with each payment method, to propose it. */
  preferredAccounts?: Partial<Record<PaymentMethod, string>>
}

/** Payment method, account and reference (except with cash) of a sale or purchase paid on the spot. They go inside the form's grid. */
export function CashPaymentFields({ control, setValue, preferredAccounts }: Props) {
  const method = useWatch({ control, name: 'paymentMethod' })
  const needsReference = METHODS_WITH_REFERENCE.includes(method)
  return (
    <>
      <Controller control={control} name="paymentMethod" render={({ field, fieldState }) => (
        <SelectField label={doc('paymentMethod')} required options={METHOD_OPTIONS} {...field} error={fieldState.error?.message} />
      )} />
      <Controller control={control} name="paymentAccount" render={({ field, fieldState }) => (
        <AccountField method={method} {...field} error={fieldState.error?.message} preferred={preferredAccounts?.[method]}
          onSuggest={(id) => setValue('paymentAccount', id, { shouldValidate: id !== '' })} />
      )} />
      {takesReference(method) && <Controller control={control} name="paymentReference" render={({ field, fieldState }) => (
        <TextField label={doc('paymentReference')} placeholder={doc('referencePlaceholder')} required={needsReference} maxLength={REFERENCE_MAX} autoComplete="off"
          hint={needsReference ? doc('referenceHint') : undefined} {...field} error={fieldState.error?.message} />
      )} />}
    </>
  )
}
