import { useEffect, useEffectEvent } from 'react'
import { Controller, useWatch, type Control, type UseFormSetValue } from 'react-hook-form'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { getErrorMessage } from '@/shared/api'
import { StrongText } from '@/shared/components/StrongText'
import { translator } from '@/shared/i18n'
import { subtractMoney, toCents } from '@/shared/lib/decimal'
import { trimPercent } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import { Alert, Button, CheckboxField, MoneyInput, SelectField, Spinner } from '@/shared/ui'
import {
  calculateWithholding, CONCEPT_LABELS, ISR_CONCEPTS, isElectronicCompany, itbisConceptsFor, rateOn, toWithholding,
  type Bases, type IsrConcept, type WithholdingConcept, type WithholdingRate, type WithholdingValues,
} from './model/withholding'
import { useGetWithholdingRatesQuery } from './withholdingApi'
import styles from './Ledger.module.css'
import { WITHHOLD_LABEL, RATES_HINT, NO_SERVICES, NO_ITBIS, ELECTRONIC_HINT, PERSON_HINT } from './model/texts'

const t = translator('ledger')
const common = translator('common')

type Props = {
  /** El formulario del pago o de la compra, visto solo por estos campos. */
  control: Control<WithholdingValues>
  setValue: UseFormSetValue<WithholdingValues>
  /** Fecha del pago: decide las tasas. */
  date: string
  /** Lo que salda este pago, con lo retenido. */
  amount: string
  /** Bases que se proponen al elegir un concepto. */
  proposed: Bases
  available: Bases
  /** El concepto que ya usó otro pago de la misma factura. */
  usedIsrConcept?: IsrConcept | null
  /** RNC (9 dígitos) o cédula (11); `null` si no se conoce. */
  supplierTaxId: string | null
  ncf: string | null
  hint?: string
  disabled?: boolean
}

/** Retención de ISR e ITBIS a un proveedor: concepto, base editable y lo que recibe. */
export function WithholdingFields({ hint, disabled, ...props }: Props) {
  const withholds = useWatch({ control: props.control, name: 'withholds' })
  return (
    <div className={styles.withholding}>
      <Controller control={props.control} name="withholds" render={({ field: { value, onChange, ...field } }) => (
        <CheckboxField label={WITHHOLD_LABEL} hint={hint} disabled={disabled} checked={value} {...field}
          onChange={(event) => onChange(event.target.checked)} />
      )} />
      {withholds && <Fields {...props} />}
    </div>
  )
}

function Fields(props: Omit<Props, 'hint' | 'disabled'>) {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { data, error, refetch, isFetching } = useGetWithholdingRatesQuery({ companyId })
  if (data) return <Taxes {...props} rates={data} />
  if (!error || isFetching) return <Spinner label={t('loadingRates')} />
  return (
    <Alert variant="error">
      <p>{t('ratesFailed', { reason: getErrorMessage(error) })}</p>
      <Button variant="link" onClick={() => void refetch()}>{common('retry')}</Button>
    </Alert>
  )
}

function Taxes({ control, setValue, date, amount, proposed, available, usedIsrConcept, supplierTaxId, ncf, rates }:
  Omit<Props, 'hint' | 'disabled'> & { rates: readonly WithholdingRate[] }) {
  const withholding = useWatch({ control, name: 'withholding' })
  const { isrConcept, itbisConcept } = withholding
  const supplier = { taxId: supplierTaxId, ncf, date }
  const itbisConcepts = itbisConceptsFor(supplier)
  const allowed = itbisConcept === '' || itbisConcepts.includes(itbisConcept)

  // La base sigue al concepto y al monto del pago; se puede corregir después.
  const propose = useEffectEvent((field: 'withholding.isrBase' | 'withholding.itbisBase', base: string) =>
    setValue(field, base, { shouldDirty: true, shouldValidate: true }))
  useEffect(() => { if (isrConcept !== '') propose('withholding.isrBase', proposed.isr) }, [isrConcept, proposed.isr])
  useEffect(() => { if (itbisConcept !== '') propose('withholding.itbisBase', proposed.itbis) }, [itbisConcept, proposed.itbis])
  // Al cambiar la fecha o el NCF, el concepto elegido puede dejar de aplicar.
  const clearItbis = useEffectEvent(() => setValue('withholding.itbisConcept', '', { shouldDirty: true }))
  useEffect(() => { if (!allowed) clearItbis() }, [allowed])

  const option = (concept: WithholdingConcept) => {
    const rate = rateOn(rates, concept, date)
    return { value: concept, label: rate === null ? CONCEPT_LABELS[concept] : `${CONCEPT_LABELS[concept]} · ${trimPercent(rate)} %` }
  }
  const { isr, itbis } = calculateWithholding(toWithholding({ withholds: true, withholding }), rates, date)
  const noIsr = toCents(available.isr) === 0n
  const noItbis = toCents(available.itbis) === 0n
  return (
    <>
      <div className={styles.withholdingGrid}>
        <Controller control={control} name="withholding.isrConcept" render={({ field, fieldState }) => (
          <SelectField label={t('isrWithholding')} disabled={noIsr} hint={noIsr ? NO_SERVICES : undefined} {...field} error={fieldState.error?.message}
            options={[{ value: '', label: t('noWithholding') }, ...(usedIsrConcept ? [usedIsrConcept] : ISR_CONCEPTS).map(option)]} />
        )} />
        {isrConcept !== '' && (
          <Controller control={control} name="withholding.isrBase" render={({ field, fieldState }) => (
            <MoneyInput label={t('servicesBase')} required allowEmpty {...field} error={fieldState.error?.message} />
          )} />
        )}
      </div>
      <div className={styles.withholdingGrid}>
        <Controller control={control} name="withholding.itbisConcept" render={({ field, fieldState }) => (
          <SelectField label={t('itbisWithholding')} disabled={noItbis} {...field} error={fieldState.error?.message}
            hint={noItbis ? NO_ITBIS : isElectronicCompany(supplier) ? ELECTRONIC_HINT : supplierTaxId?.length === 11 ? PERSON_HINT : undefined}
            options={[{ value: '', label: t('noWithholding') }, ...itbisConcepts.map(option)]} />
        )} />
        {itbisConcept !== '' && (
          <Controller control={control} name="withholding.itbisBase" render={({ field, fieldState }) => (
            <MoneyInput label={t('itbisBase')} required allowEmpty {...field} error={fieldState.error?.message} />
          )} />
        )}
      </div>
      <p className={styles.after} aria-live="polite">
        <StrongText>{t('withheldPreview', { isr: formatMoney(isr?.amount ?? '0.00'), itbis: formatMoney(itbis?.amount ?? '0.00') })}</StrongText><br />
        <StrongText>{t('supplierGets', { amount: formatMoney(subtractMoney(subtractMoney(amount, isr?.amount ?? '0.00'), itbis?.amount ?? '0.00')) })}</StrongText>
      </p>
      <p className={styles.withholdingHint}>{RATES_HINT}</p>
    </>
  )
}
