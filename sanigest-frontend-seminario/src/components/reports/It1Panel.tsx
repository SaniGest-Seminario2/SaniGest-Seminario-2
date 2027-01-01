import { zodResolver } from '@hookform/resolvers/zod'
import { useId, useState, type ReactNode } from 'react'
import { Controller, useForm, useWatch, type Control } from 'react-hook-form'
import { Link } from 'react-router'
import { StrongText } from '@/components/common/StrongText'
import { FormNotice } from '@/components/common/FormNotice'
import { Indicators } from '@/components/common/Indicators'
import { featureFlags } from '@/shared/config/env'
import { applyServerErrors } from '@/errors/applyServerErrors'
import { useSingleSubmit } from '@/hooks/common/useSingleSubmit'
import { translator } from '@/shared/i18n'
import { formatBusinessDate, todayIso } from '@/shared/lib/businessDate'
import { formatDateTime } from '@/shared/lib/formatDate'
import { formatMoney, formatMoneyAmount } from '@/shared/lib/money'
import { Actions, Alert, Badge, Button, MoneyInput, Panel, TextField } from '@/components/ui'
import { useGetPurchasesIt1Query, useGetSalesIt1Query, useSaveIt1DraftMutation } from '@/apis/reports/it1Api'
import { FilingPanel } from './FilingPanel'
import { ANNEX_A, CARDS_PATH } from '@/services/reports/officialTexts'
import {
  COEFFICIENT_LABEL, PAID_COLUMNS, calculateIt1, entriesFormValues, entriesOf, IT1_FIELDS, it1DueDate, it1Schema, type Box, type It1FormValues, type PaidBox, type PurchasesIt1,
  type SalesIt1, type Section,
} from '@/services/reports/it1'
import { addMonths, monthLabel } from '@/services/reports/monthClosing'
import { useReportsAccess } from '@/hooks/access/reportsAccess'
import { useReportMonth } from '@/hooks/reports/useReportMonth'
import styles from './Reports.module.css'
import { MonthPicker, TaxReportResult } from './TaxReport'
import { SAVE_DRAFT } from '@/constants/reports'

const t = translator('reports')
const common = translator('common')
const doc = translator('documents')

export const REPORT_IT1 = 'IT-1'

type MoneyField = Exclude<keyof It1FormValues, 'adjustmentCount'>
type Field = { name: MoneyField; label: string; hint?: string }

const PAID_FIELDS: readonly Field[] = [
  { name: 'importItbis', label: t('importItbis'), hint: t('importItbisHint') },
  { name: 'importItbisProportional', label: t('importProportional'), hint: t('importProportionalHint') },
]
const WITHHELD_FIELDS: readonly Field[] = [
  { name: 'cardWithheld', label: t('cardWithheld'), hint: CARDS_PATH },
  { name: 'stateWithheld', label: t('stateWithheld'), hint: t('stateWithheldHint') },
]
const CREDIT_FIELDS: readonly Field[] = [
  { name: 'compensable', label: t('compensable'), hint: t('compensableHint') },
  { name: 'compensations', label: t('compensations') },
]
const ON_ACCOUNT_FIELDS: readonly Field[] = [
  { name: 'paymentsOnAccount', label: t('onAccount') },
  { name: 'withholdingPaymentsOnAccount', label: t('withholdingOnAccount') },
]

/** It requires the permissions of the 606 and the 607; saving, `REPORTS_EXPORT`. */
export function It1Panel({ companyId }: { companyId: number }) {
  const [month, selectMonth] = useReportMonth()
  const options = { refetchOnMountOrArgChange: true }
  const sales = useGetSalesIt1Query({ companyId, month }, options)
  const purchases = useGetPurchasesIt1Query({ companyId, month }, options)
  const isFetching = sales.isFetching || purchases.isFetching
  const both = {
    // The form starts with this data: here it does wait for the freshly requested data.
    currentData: !isFetching && sales.currentData && purchases.currentData ? { sales: sales.currentData, purchases: purchases.currentData } : undefined,
    error: sales.error ?? purchases.error,
    isFetching,
    refetch: () => { void sales.refetch(); void purchases.refetch() },
  }
  return (
    <>
      <MonthPicker month={month} onChange={selectMonth} />
      <FilingPanel key={month} companyId={companyId} month={month} form="IT1" />
      <TaxReportResult format={REPORT_IT1} query={both}>
        {(data) => <Report key={month} companyId={companyId} month={month} {...data} />}
      </TaxReportResult>
    </>
  )
}

type ReportProps = { companyId: number; month: string; sales: SalesIt1; purchases: PurchasesIt1 }

function Report({ companyId, month, sales, purchases }: ReportProps) {
  const { canExport } = useReportsAccess()
  const { control, register, handleSubmit, setError, formState: { errors, isDirty }, reset } = useForm<It1FormValues>({
    resolver: zodResolver(it1Schema(sales.itbisWithheld)), defaultValues: entriesFormValues(sales),
  })
  const values = useWatch({ control }) as It1FormValues
  const it1 = calculateIt1(sales, purchases, entriesOf(values))
  const [saveDraft] = useSaveIt1DraftMutation()
  const [savedAt, setSavedAt] = useState(sales.draft?.savedAt ?? null)
  const [notice, setNotice] = useState<string | null>(null)
  const [save, saving] = useSingleSubmit(async (form: It1FormValues) => {
    setNotice(null)
    const entries = entriesOf(form)
    const { data, error } = await saveDraft({ companyId, month, draft: { ...entries, newCredit: calculateIt1(sales, purchases, entries).newCredit } })
    if (data) {
      setSavedAt(data.savedAt)
      reset(form)
    } else {
      setNotice(applyServerErrors(error, setError, IT1_FIELDS))
    }
  })
  const due = it1DueDate(month)
  const inCredit = Number(it1.newCredit) > 0
  const carriedDiffers = sales.draft !== null && sales.carriedCredit !== null && sales.carriedCredit !== values.previousCredit
  const fields = (list: readonly Field[]) => list.map((f) => <Amount key={f.name} {...f} control={control} disabled={!canExport || saving} />)
  return (
    <>
      <Indicators items={[
        { label: t('itbisCharged'), value: formatMoney(it1.charged) }, { label: t('itbisDeductible'), value: formatMoney(it1.deductible) },
        inCredit ? { label: t('newCredit'), value: formatMoney(it1.newCredit) } : { label: t('itbisDue'), value: formatMoney(it1.due) },
        { label: t('withheldFromSuppliers'), value: formatMoney(it1.withheld) }, { label: t('grandTotal'), value: formatMoney(it1.total) },
      ]} />
      <Warnings month={month} sales={sales} purchases={purchases} negative={it1.negative} due={due} />
      <Panel className={styles.report}>
        <div className={styles.head}>
          <h2>{t('otherData')}</h2>
          {featureFlags.mockReports && <Badge tone="info">{common('mockBadge')}</Badge>}
        </div>
        <form onSubmit={(event) => void handleSubmit((form) => save(form))(event)} noValidate className={styles.form}>
          <FormNotice>{notice && <Alert variant="error">{notice}</Alert>}</FormNotice>
          <p className={styles.note}>{t('entriesNote')}</p>
          <div className={styles.groups}>
            <FieldGroup title={t('credits')}>
              <Amount name="previousCredit" label={t('previousCredit')} control={control} disabled={!canExport || saving}
                hint={carriedDiffers ? t('carriedHint', { month: monthLabel(addMonths(month, -1)), amount: formatMoney(sales.carriedCredit ?? '') })
                  : t('box34Hint')} />
              {fields(CREDIT_FIELDS)}
            </FieldGroup>
            <FieldGroup title={t('customs')}>{fields(PAID_FIELDS)}</FieldGroup>
            <FieldGroup title={t('withheldFromYou')}>{fields(WITHHELD_FIELDS)}</FieldGroup>
            <FieldGroup title={t('paymentsOnAccount')}>{fields(ON_ACCOUNT_FIELDS)}</FieldGroup>
            <FieldGroup title={t('unsoldGoods')}>
              <TextField label={t('adjustmentCount')} inputMode="numeric" disabled={!canExport || saving}
                hint={t('adjustmentCountHint')} error={errors.adjustmentCount?.message} {...register('adjustmentCount')} />
              <Amount name="adjustmentAmount" label={t('adjustmentAmount')} hint={t('adjustmentAmountHint')}
                control={control} disabled={!canExport || saving} />
            </FieldGroup>
          </div>
          {canExport && (
            <Actions>
              <span className={styles.note} role="status">
                {isDirty ? t('unsaved') : savedAt && t('savedAt', { date: formatDateTime(savedAt) })}
              </span>
              <Button type="submit" loading={saving} loadingText={common('saving')}>{SAVE_DRAFT}</Button>
            </Actions>
          )}
        </form>
      </Panel>
      <Panel className={styles.report}>
        <div className={styles.head}><h2>{t('formOf', { form: ANNEX_A, month: monthLabel(month) })}</h2></div>
        <p className={styles.note}>{t('annexNote')}</p>
        {it1.annex.map((section) => <BoxTable key={section.title} form={ANNEX_A} section={section} />)}
        <PaidTable section={it1.paid} coefficient={it1.coefficient} />
      </Panel>
      <Panel className={styles.report}>
        <div className={styles.head}><h2>{t('formOf', { form: REPORT_IT1, month: monthLabel(month) })}</h2></div>
        <p className={styles.note}>
          {t('it1Note', { due: formatBusinessDate(due) })}
        </p>
        {it1.form.map((section) => <BoxTable key={section.title} form="IT-1" section={section} />)}
      </Panel>
      <p className={styles.note}>
        {t('it1Footer')} {t('notCovered')}
      </p>
    </>
  )
}

function FieldGroup({ title, children }: { title: string; children: ReactNode }) {
  const id = useId()
  return (
    <div role="group" aria-labelledby={id} className={styles.group}>
      <h3 id={id}>{title}</h3>
      <div className={styles.fields}>{children}</div>
    </div>
  )
}

function Amount({ name, label, hint, control, disabled }: Field & { control: Control<It1FormValues>; disabled: boolean }) {
  return (
    <Controller control={control} name={name} render={({ field, fieldState }) => (
      <MoneyInput label={label} hint={hint} disabled={disabled} {...field} error={fieldState.error?.message} />
    )} />
  )
}

type WarningsProps = { month: string; sales: SalesIt1; purchases: PurchasesIt1; negative: boolean; due: string }

function Warnings({ month, sales, purchases, negative, due }: WarningsProps) {
  const mixed = Number(sales.exempt) > 0 && Number(sales.taxed18) + Number(sales.taxed16) + Number(sales.assetSales) + Number(sales.exemptByDestination) > 0
  const noProportional = Number(purchases.proportional.goods) + Number(purchases.proportional.services) === 0
  return (
    <>
      {todayIso() > due && <Alert>{t('deadlinePassed', { month: monthLabel(month), date: formatBusinessDate(due) })}</Alert>}
      {(sales.drafts > 0 || purchases.drafts > 0) && (
        <Alert>
          <StrongText as={(text, i) => <Link to={i === 0 ? '/invoices' : '/purchases'}>{text}</Link>}>
            {t('draftsIt1', { invoices: sales.drafts, purchases: purchases.drafts })}
          </StrongText>
        </Alert>
      )}
      {Number(purchases.leftOut) !== 0 && (
        <Alert variant="error" title={t('leftOutTitle')}>
          <StrongText as={(text) => <Link to={`/reports/606?month=${month}`}>{text}</Link>}>
            {t('leftOutText', { amount: formatMoney(purchases.leftOut) })}
          </StrongText>
        </Alert>
      )}
      {mixed && noProportional && (
        <Alert title={t('mixedTitle')}>
          {t('mixedText')}
        </Alert>
      )}
      {negative && (
        <Alert variant="error" title={t('negativeTitle')}>
          {t('negativeText')}
        </Alert>
      )}
    </>
  )
}

function BoxTable({ form, section: { title, boxes } }: { form: string; section: Section<Box> }) {
  const counted = boxes.some((b) => b.count !== undefined)
  return (
    <div className={`${styles.scroll} ${styles.after}`}>
      <table className={styles.table}>
        <caption className={styles.caption}>{title}</caption>
        <thead className="visually-hidden">
          <tr><th scope="col">{t('boxOf', { form })}</th>{counted && <th scope="col">{doc('quantity')}</th>}<th scope="col">{t('boxAmount')}</th></tr>
        </thead>
        <tbody>
          {boxes.map((b) => (
            <tr key={b.box} className={b.total ? styles.subtotal : undefined}>
              <th scope="row"><span className={styles.box}>{b.box}</span>{b.label}</th>
              {counted && <td>{b.count}</td>}
              <td>{formatMoneyAmount(b.amount)}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  )
}

function PaidTable({ section: { title, boxes }, coefficient }: { section: Section<PaidBox>; coefficient: string }) {
  return (
    <div className={`${styles.scroll} ${styles.after}`}>
      <table className={styles.table}>
        <caption className={styles.caption}>{title}</caption>
        <thead><tr><th scope="col">{t('box')}</th>{PAID_COLUMNS.map((c) => <th key={c} scope="col" className={styles.number}>{c}</th>)}</tr></thead>
        <tbody>
          {boxes.flatMap((b) => [
            ...(b.box === 55 ? [
              <tr key={54}>
                <th scope="row"><span className={styles.box}>54</span>{COEFFICIENT_LABEL}</th><td colSpan={4}>{coefficient} %</td>
              </tr>,
            ] : []),
            <tr key={b.box} className={b.total ? styles.subtotal : undefined}>
              <th scope="row"><span className={styles.box}>{b.box}</span>{b.label}</th>
              {b.columns.map((amount, i) => <td key={PAID_COLUMNS[i]}>{formatMoneyAmount(amount)}</td>)}
            </tr>,
          ])}
        </tbody>
      </table>
    </div>
  )
}
