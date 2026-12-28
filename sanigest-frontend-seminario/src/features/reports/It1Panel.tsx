import { zodResolver } from '@hookform/resolvers/zod'
import { useId, useState, type ReactNode } from 'react'
import { Controller, useForm, useWatch, type Control } from 'react-hook-form'
import { Link } from 'react-router'
import { FormNotice } from '@/shared/components/FormNotice'
import { Indicators } from '@/shared/components/Indicators'
import { featureFlags } from '@/shared/config/env'
import { applyServerErrors } from '@/shared/forms/applyServerErrors'
import { useSingleSubmit } from '@/shared/hooks/useSingleSubmit'
import { formatBusinessDate, todayIso } from '@/shared/lib/businessDate'
import { formatDateTime } from '@/shared/lib/formatDate'
import { formatMoney, formatMoneyAmount } from '@/shared/lib/money'
import { Actions, Alert, Badge, Button, MoneyInput, Panel, TextField } from '@/shared/ui'
import { useGetPurchasesIt1Query, useGetSalesIt1Query, useSaveIt1DraftMutation } from './api/it1Api'
import { FilingPanel } from './FilingPanel'
import {
  calculateIt1, entriesFormValues, entriesOf, IT1_FIELDS, it1DueDate, it1Schema, type Box, type It1FormValues, type PaidBox, type PurchasesIt1,
  type SalesIt1, type Section,
} from './model/it1'
import { addMonths, monthLabel } from './model/monthClosing'
import { useReportsAccess } from './model/reportsAccess'
import { useReportMonth } from './model/useReportMonth'
import styles from './Reports.module.css'
import { MonthPicker, TaxReportResult } from './TaxReport'

export const REPORT_IT1 = 'IT-1'
export const SAVE_DRAFT = 'Guardar borrador'
export const NOT_COVERED = 'Este borrador no cubre exportaciones, constructoras, comisionistas, regímenes especiales, notas de débito ni la venta de '
  + 'pasajes o alojamiento por comisión. Si tu empresa hace algo de esto, complétalo en la Oficina Virtual.'
const PAID_COLUMNS = ['Compras locales', 'Servicios', 'Importaciones', 'Total']

type MoneyField = Exclude<keyof It1FormValues, 'adjustmentCount'>
type Field = { name: MoneyField; label: string; hint?: string }

const PAID_FIELDS: readonly Field[] = [
  { name: 'importItbis', label: 'ITBIS pagado en aduanas', hint: 'El de tus importaciones destinadas a ventas gravadas.' },
  { name: 'importItbisProportional', label: 'ITBIS de aduanas sujeto a proporcionalidad', hint: 'Si lo importado sirve a ventas gravadas y exentas.' },
]
const WITHHELD_FIELDS: readonly Field[] = [
  { name: 'cardWithheld', label: 'ITBIS retenido por las tarjetas', hint: 'Oficina Virtual › Consultas › Norma 08-04.' },
  { name: 'stateWithheld', label: 'ITBIS retenido por el Estado', hint: 'La parte de lo que te retuvieron tus clientes que retuvo una institución pública.' },
]
const CREDIT_FIELDS: readonly Field[] = [
  { name: 'compensable', label: 'Saldos compensables autorizados', hint: 'De otros impuestos.' },
  { name: 'compensations', label: 'Compensaciones o reembolsos autorizados' },
]
const ON_ACCOUNT_FIELDS: readonly Field[] = [
  { name: 'paymentsOnAccount', label: 'Pagos a cuenta del ITBIS' },
  { name: 'withholdingPaymentsOnAccount', label: 'Pagos a cuenta de las retenciones' },
]

/** Requiere los permisos del 606 y del 607; guardar, `REPORTS_EXPORT`. */
export function It1Panel({ companyId }: { companyId: number }) {
  const [month, selectMonth] = useReportMonth()
  const options = { refetchOnMountOrArgChange: true }
  const sales = useGetSalesIt1Query({ companyId, month }, options)
  const purchases = useGetPurchasesIt1Query({ companyId, month }, options)
  const isFetching = sales.isFetching || purchases.isFetching
  const both = {
    // El formulario arranca con estos datos: aquí sí se espera a los recién pedidos.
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
        { label: 'ITBIS cobrado', value: formatMoney(it1.charged) }, { label: 'ITBIS deducible', value: formatMoney(it1.deductible) },
        inCredit ? { label: 'Nuevo saldo a favor', value: formatMoney(it1.newCredit) } : { label: 'ITBIS a pagar', value: formatMoney(it1.due) },
        { label: 'Retenido a proveedores', value: formatMoney(it1.withheld) }, { label: 'Total general', value: formatMoney(it1.total) },
      ]} />
      <Warnings month={month} sales={sales} purchases={purchases} negative={it1.negative} due={due} />
      <Panel className={styles.report}>
        <div className={styles.head}>
          <h2>Otros datos de la declaración</h2>
          {featureFlags.mockReports && <Badge tone="info">Datos de prueba</Badge>}
        </div>
        <form onSubmit={(event) => void handleSubmit((form) => save(form))(event)} noValidate className={styles.form}>
          <FormNotice>{notice && <Alert variant="error">{notice}</Alert>}</FormNotice>
          <p className={styles.note}>Las casillas de abajo se recalculan mientras escribes. Deja en 0 lo que no aplique.</p>
          <div className={styles.groups}>
            <FieldGroup title="Saldos a favor">
              <Amount name="previousCredit" label="Saldo a favor anterior" control={control} disabled={!canExport || saving}
                hint={carriedDiffers ? `El borrador de ${monthLabel(addMonths(month, -1))} dio ${formatMoney(sales.carriedCredit ?? '')}.`
                  : 'La casilla 34 de la declaración del mes anterior.'} />
              {fields(CREDIT_FIELDS)}
            </FieldGroup>
            <FieldGroup title="Aduanas">{fields(PAID_FIELDS)}</FieldGroup>
            <FieldGroup title="Lo que te retuvieron">{fields(WITHHELD_FIELDS)}</FieldGroup>
            <FieldGroup title="Pagos a cuenta">{fields(ON_ACCOUNT_FIELDS)}</FieldGroup>
            <FieldGroup title="Mercancía que salió sin venderse">
              <TextField label="Retiros, muestras y faltantes: cantidad" inputMode="numeric" disabled={!canExport || saving}
                hint="Mercancía para uso propio, regalada o que falta en el inventario." error={errors.adjustmentCount?.message} {...register('adjustmentCount')} />
              <Amount name="adjustmentAmount" label="Retiros, muestras y faltantes: monto" hint="Al costo, sin ITBIS. Se grava al 18 %."
                control={control} disabled={!canExport || saving} />
            </FieldGroup>
          </div>
          {canExport && (
            <Actions>
              <span className={styles.note} role="status">
                {isDirty ? 'Hay cambios sin guardar' : savedAt && `Guardado el ${formatDateTime(savedAt)}`}
              </span>
              <Button type="submit" loading={saving} loadingText="Guardando…">{SAVE_DRAFT}</Button>
            </Actions>
          )}
        </form>
      </Panel>
      <Panel className={styles.report}>
        <div className={styles.head}><h2>Anexo A de {monthLabel(month)}</h2></div>
        <p className={styles.note}>En la Oficina Virtual se completa primero el Anexo A. Deja en cero las casillas que no aparecen aquí.</p>
        {it1.annex.map((section) => <BoxTable key={section.title} form="Anexo A" section={section} />)}
        <PaidTable section={it1.paid} coefficient={it1.coefficient} />
      </Panel>
      <Panel className={styles.report}>
        <div className={styles.head}><h2>IT-1 de {monthLabel(month)}</h2></div>
        <p className={styles.note}>
          Envía antes el 606, el 607 y el 608. El IT-1 se presenta y se paga a más tardar el {formatBusinessDate(due)}. Si te atrasas, la Oficina Virtual
          suma recargos e intereses, que no están aquí.
        </p>
        {it1.form.map((section) => <BoxTable key={section.title} form="IT-1" section={section} />)}
      </Panel>
      <p className={styles.note}>
        El ITBIS de las compras es el del 606, repartido entre bienes y servicios según su importe. Lo retenido a proveedores va por la fecha del pago; a una
        empresa a la que se le retuvo todo el ITBIS, salvo por seguridad, se la cuenta como acogida al RST (casillas 44 y 45): si es una entidad
        no lucrativa, pasa ese monto a la casilla 40. {NOT_COVERED}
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
      {todayIso() > due && <Alert>El plazo para declarar {monthLabel(month)} venció el {formatBusinessDate(due)}.</Alert>}
      {(sales.drafts > 0 || purchases.drafts > 0) && (
        <Alert>
          Hay borradores con fecha de este mes que no se incluyen: {sales.drafts} de <Link to="/invoices">facturas</Link> y {purchases.drafts} de{' '}
          <Link to="/purchases">compras y gastos</Link>.
        </Alert>
      )}
      {Number(purchases.leftOut) !== 0 && (
        <Alert variant="error" title="Hay ITBIS que no se puede deducir">
          Son {formatMoney(purchases.leftOut)} de registros que no van en el archivo del 606, y la DGII no admite más adelanto que el reportado
          allí. <Link to={`/reports/606?month=${month}`}>Revisa el 606</Link>.
        </Alert>
      )}
      {mixed && noProportional && (
        <Alert title="Vendiste con y sin ITBIS">
          El ITBIS de las compras que sirven para ambas ventas solo se deduce en parte. Ninguna compra de este mes lo indica: se marca al registrarla, en los datos para
          el 606.
        </Alert>
      )}
      {negative && (
        <Alert variant="error" title="Hay casillas negativas">
          Las notas de crédito del mes superan lo vendido o lo comprado, y la Oficina Virtual no admite montos negativos. Consulta con la DGII cómo
          declararlo.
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
          <tr><th scope="col">Casilla del {form}</th>{counted && <th scope="col">Cantidad</th>}<th scope="col">Monto</th></tr>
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
        <thead><tr><th scope="col">Casilla</th>{PAID_COLUMNS.map((c) => <th key={c} scope="col" className={styles.number}>{c}</th>)}</tr></thead>
        <tbody>
          {boxes.flatMap((b) => [
            ...(b.box === 55 ? [
              <tr key={54}>
                <th scope="row"><span className={styles.box}>54</span>Coeficiente de proporcionalidad</th><td colSpan={4}>{coefficient} %</td>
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
