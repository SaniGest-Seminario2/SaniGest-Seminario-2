import { useEffect, useEffectEvent } from 'react'
import { Controller, useWatch, type Control, type UseFormSetValue } from 'react-hook-form'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { getErrorMessage } from '@/errors/apiError'
import { StrongText } from '@/components/common/StrongText'
import { translator } from '@/shared/i18n'
import { subtractMoney, toCents } from '@/shared/lib/decimal'
import { trimPercent } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import { Alert, Button, CheckboxField, MoneyInput, SelectField, Spinner } from '@/components/ui'
import {
  calculateWithholding, CONCEPT_LABELS, isElectronicCompany, itbisConceptsFor, rateOn, toWithholding, type WithholdingBases, type WithholdingConcept,
  type WithholdingRate, type WithholdingValues,
} from '@/services/shared-ledger/withholding'
import { ISR_CONCEPTS, type IsrConcept } from '@/types/sharedLedger'
import { useGetWithholdingRatesQuery } from '@/apis/shared-ledger/withholdingApi'
import styles from './Ledger.module.css'
import { WITHHOLD_LABEL, RATES_HINT, NO_SERVICES, NO_ITBIS, ELECTRONIC_HINT, PERSON_HINT } from '@/constants/sharedLedger'

const t = translator('ledger')
const common = translator('common')

type Props = {
  /** The payment's or purchase's form, seen only through these fields. */
  control: Control<WithholdingValues>
  setValue: UseFormSetValue<WithholdingValues>
  /** Payment date: it decides the rates. */
  date: string
  /** What this payment settles, including what is withheld. */
  amount: string
  /** Bases that are proposed when choosing a concept. */
  proposed: WithholdingBases
  available: WithholdingBases
  /** The concept another payment of the same invoice already used. */
  usedIsrConcept?: IsrConcept | null
  /** RNC (9 digits) or national ID (11); `null` if it is not known. */
  supplierTaxId: string | null
  ncf: string | null
  hint?: string
  disabled?: boolean
}

/** ISR and ITBIS withholding from a supplier: concept, editable base and what they receive. */
export function WithholdingFields({ hint, disabled, ...props }: Props) {
  const withholds = useWatch({ control: props.control, name: 'withholds' })
  return (
    <div className={styles.withholding}>
      <Controller control={props.control} name="withholds" render={({ field: { value, onChange, ...field } }) => (
        <CheckboxField label={WITHHOLD_LABEL} hint={hint} disabled={disabled} checked={value} {...field}
          onChange={(event) => onChange(event.target.checked)} />
      )} />
      {withholds && <WithholdingFieldset {...props} />}
    </div>
  )
}

function WithholdingFieldset(props: Omit<Props, 'hint' | 'disabled'>) {
  const companyId = useActiveCompanyId() as number
  const { data, error, refetch, isFetching } = useGetWithholdingRatesQuery({ companyId })
  if (data) return <WithheldTaxes {...props} rates={data} />
  if (!error || isFetching) return <Spinner label={t('loadingRates')} />
  return (
    <Alert variant="error">
      <p>{t('ratesFailed', { reason: getErrorMessage(error) })}</p>
      <Button variant="link" onClick={() => void refetch()}>{common('retry')}</Button>
    </Alert>
  )
}

function WithheldTaxes({ control, setValue, date, amount, proposed, available, usedIsrConcept, supplierTaxId, ncf, rates }:
  Omit<Props, 'hint' | 'disabled'> & { rates: readonly WithholdingRate[] }) {
  const withholding = useWatch({ control, name: 'withholding' })
  const { isrConcept, itbisConcept } = withholding
  const supplier = { taxId: supplierTaxId, ncf, date }
  const itbisConcepts = itbisConceptsFor(supplier)
  const allowed = itbisConcept === '' || itbisConcepts.includes(itbisConcept)

  // The base follows the concept and the payment's amount; it can be corrected afterwards.
  const propose = useEffectEvent((field: 'withholding.isrBase' | 'withholding.itbisBase', base: string) =>
    setValue(field, base, { shouldDirty: true, shouldValidate: true }))
  useEffect(() => { if (isrConcept !== '') propose('withholding.isrBase', proposed.isr) }, [isrConcept, proposed.isr])
  useEffect(() => { if (itbisConcept !== '') propose('withholding.itbisBase', proposed.itbis) }, [itbisConcept, proposed.itbis])
  // When the date or the NCF changes, the chosen concept may stop applying.
  const clearItbis = useEffectEvent(() => setValue('withholding.itbisConcept', '', { shouldDirty: true }))
  useEffect(() => { if (!allowed) clearItbis() }, [allowed])

  const toConceptOption = (concept: WithholdingConcept) => {
    const rate = rateOn(rates, concept, date)
    return { value: concept, label: rate === null ? CONCEPT_LABELS[concept] : `${CONCEPT_LABELS[concept]} · ${trimPercent(rate)} %` }
  }
  const { isr, itbis } = calculateWithholding(toWithholding({ withholds: true, withholding }), rates, date)
  const noIsr = toCents(available.isr) === 0n
  const noItbis = toCents(available.itbis) === 0n
  // A list with nothing to choose is not drawn; if the concept was already chosen, it stays so that it can be removed.
  const isrApplies = !noIsr || isrConcept !== ''
  const itbisApplies = !noItbis || itbisConcept !== ''
  return (
    <>
      <div className={styles.withholdingGrid}>
        <Controller control={control} name="withholding.isrConcept" render={({ field, fieldState }) => (!isrApplies
          ? <NotApplicable label={t('isrWithholding')} reason={NO_SERVICES} error={fieldState.error?.message} />
          : <SelectField label={t('isrWithholding')} hint={noIsr ? NO_SERVICES : undefined} {...field} error={fieldState.error?.message}
            options={[{ value: '', label: t('noWithholding') }, ...(usedIsrConcept ? [usedIsrConcept] : ISR_CONCEPTS).map(toConceptOption)]} />
        )} />
        {isrConcept !== '' && (
          <Controller control={control} name="withholding.isrBase" render={({ field, fieldState }) => (
            <MoneyInput label={t('servicesBase')} required allowEmpty {...field} error={fieldState.error?.message} />
          )} />
        )}
      </div>
      <div className={styles.withholdingGrid}>
        <Controller control={control} name="withholding.itbisConcept" render={({ field, fieldState }) => (!itbisApplies
          ? <NotApplicable label={t('itbisWithholding')} reason={NO_ITBIS} error={fieldState.error?.message} />
          : <SelectField label={t('itbisWithholding')} {...field} error={fieldState.error?.message}
            hint={noItbis ? NO_ITBIS : isElectronicCompany(supplier) ? ELECTRONIC_HINT : supplierTaxId?.length === 11 ? PERSON_HINT : undefined}
            options={[{ value: '', label: t('noWithholding') }, ...itbisConcepts.map(toConceptOption)]} />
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

/** A tax that cannot be withheld here, and why. */
function NotApplicable({ label, reason, error }: { label: string; reason: string; error?: string }) {
  return (
    <div className={styles.notApplicable}>
      <strong>{label}</strong>
      <p className={styles.withholdingHint}>{reason}</p>
      {error && <p className={styles.danger} role="alert">{error}</p>}
    </div>
  )
}
