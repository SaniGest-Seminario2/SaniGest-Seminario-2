import { useEffect, useEffectEvent } from 'react'
import { Controller, useWatch, type Control, type UseFormSetValue } from 'react-hook-form'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { getErrorMessage } from '@/shared/api'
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

export const WITHHOLD_LABEL = 'Retener impuestos al proveedor'
export const RATES_HINT = 'Las tasas son las de la fecha del pago. Confirma con tu contador si dudas.'
export const NO_SERVICES = 'No quedan servicios a los que retenerles: el ISR no se retiene sobre bienes.'
export const NO_ITBIS = 'No queda ITBIS facturado por retener.'
export const ELECTRONIC_HINT = 'Es una empresa y facturó con e-CF: no se le retiene ITBIS por servicios (Norma 02-2026).'
export const PERSON_HINT = 'El proveedor tiene cédula: es una persona física.'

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
  if (!error || isFetching) return <Spinner label="Cargando tasas" />
  return (
    <Alert variant="error">
      <p>No se pudieron cargar las tasas. {getErrorMessage(error)}</p>
      <Button variant="link" onClick={() => void refetch()}>Reintentar</Button>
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
          <SelectField label="Retención de ISR" disabled={noIsr} hint={noIsr ? NO_SERVICES : undefined} {...field} error={fieldState.error?.message}
            options={[{ value: '', label: 'No retener' }, ...(usedIsrConcept ? [usedIsrConcept] : ISR_CONCEPTS).map(option)]} />
        )} />
        {isrConcept !== '' && (
          <Controller control={control} name="withholding.isrBase" render={({ field, fieldState }) => (
            <MoneyInput label="Servicios sin ITBIS" required allowEmpty {...field} error={fieldState.error?.message} />
          )} />
        )}
      </div>
      <div className={styles.withholdingGrid}>
        <Controller control={control} name="withholding.itbisConcept" render={({ field, fieldState }) => (
          <SelectField label="Retención de ITBIS" disabled={noItbis} {...field} error={fieldState.error?.message}
            hint={noItbis ? NO_ITBIS : isElectronicCompany(supplier) ? ELECTRONIC_HINT : supplierTaxId?.length === 11 ? PERSON_HINT : undefined}
            options={[{ value: '', label: 'No retener' }, ...itbisConcepts.map(option)]} />
        )} />
        {itbisConcept !== '' && (
          <Controller control={control} name="withholding.itbisBase" render={({ field, fieldState }) => (
            <MoneyInput label="ITBIS facturado" required allowEmpty {...field} error={fieldState.error?.message} />
          )} />
        )}
      </div>
      <p className={styles.after} aria-live="polite">
        ISR retenido: <strong>{formatMoney(isr?.amount ?? '0.00')}</strong> · ITBIS retenido: <strong>{formatMoney(itbis?.amount ?? '0.00')}</strong><br />
        El proveedor recibe: <strong>{formatMoney(subtractMoney(subtractMoney(amount, isr?.amount ?? '0.00'), itbis?.amount ?? '0.00'))}</strong>
      </p>
      <p className={styles.withholdingHint}>{RATES_HINT}</p>
    </>
  )
}
