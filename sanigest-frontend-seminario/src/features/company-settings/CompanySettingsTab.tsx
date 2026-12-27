import { zodResolver } from '@hookform/resolvers/zod'
import { useEffect, useRef, useState, type ChangeEvent } from 'react'
import { Controller, useForm, type FieldErrors, type UseFormSetError } from 'react-hook-form'
import { useBlocker, useSearchParams } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { NoAccessPage, NotFoundPage } from '@/pages/pages'
import { getErrorMessage, isApiError, isUncertainWrite } from '@/shared/api'
import { featureFlags } from '@/shared/config/env'
import { applyServerErrors } from '@/shared/forms/applyServerErrors'
import {
  Actions, Alert, Button, CheckboxField, ConfirmDialog, MoneyInput, Panel, SelectField, Spinner, Tabs, TextField, type TabItem,
} from '@/shared/ui'
import { InvoiceEmailPlanNote } from '@/features/subscription/InvoiceEmailPlanNote'
import { useGetCompanySettingsQuery, useUpdateCompanySettingsMutation } from './api/companySettingsApi'
import { MESSAGES } from './model/messages'
import {
  creditTermOptions, DATE_FORMAT_OPTIONS, FISCAL_YEAR_OPTIONS, INVOICING_OPTIONS, ITBIS_OPTIONS, LANGUAGE_OPTIONS,
  QUANTITY_DECIMALS_OPTIONS, RECEIPT_TYPE_LABELS, VALUATION_OPTIONS,
} from './model/options'
import {
  companySettingsSchema, sectionOf, SETTINGS_FIELDS, toFormValues, type CompanySettingsForm,
  type CompanySettingsFormOutput, type SettingsField,
} from './model/schema'
import { useCompanySettingsAccess } from './model/settingsAccess'
import { RECEIPT_TYPES, SECTION_LABELS, SETTINGS_SECTIONS, type CompanySettingsBody, type SettingsSection } from './model/types'
import styles from './CompanySettingsTab.module.css'

const FINANCE_NOTE = 'Los saldos de apertura no son ingresos ni egresos del período. Las existencias iniciales van en '
  + 'cada producto, y lo que ya te debían o debías se importa en Cuentas por cobrar y Cuentas por pagar.'

/** Ruta `/team/settings`: con el flag apagado la ruta no existe. */
export function CompanySettingsRoute() {
  const { canRead, isLoading } = useCompanySettingsAccess()
  if (!featureFlags.companySettings) return <NotFoundPage />
  if (canRead) return <CompanySettingsTab />
  return isLoading ? <Spinner /> : <NoAccessPage />
}

/** `section.panel.sg-panel` de la maqueta (pages/empresas.html, data-panel="configuracion"). */
export function CompanySettingsTab() {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { canUpdate } = useCompanySettingsAccess()
  const { data, error, isLoading, refetch } = useGetCompanySettingsQuery(companyId)

  let content
  if (isLoading) {
    content = <Spinner label="Cargando configuración…" />
  } else if (isApiError(error) && error.status === 404) {
    // Contrato propuesto: hasta que el backend lo implemente, el gateway responde 404.
    content = <Alert variant="info">{MESSAGES.notAvailable}</Alert>
  } else if (error || !data) {
    content = (
      <Alert variant="error">
        <p>{getErrorMessage(error)}</p>
        <Button variant="link" onClick={() => void refetch()}>Reintentar</Button>
      </Alert>
    )
  } else {
    // La `key` remonta el formulario si cambia la empresa: nunca se mezclan datos de dos empresas.
    content = <SettingsForm key={companyId} companyId={companyId} initial={data} canUpdate={canUpdate} />
  }

  return (
    <Panel className={styles.panel}>
      <h2>Configuración de empresa</h2>
      <p className={styles.muted}>Datos de apertura y preferencias.</p>
      {content}
    </Panel>
  )
}

/** True si algún valor (a cualquier profundidad) es `true`: así marca react-hook-form los campos cambiados. */
function hasTrue(value: unknown): boolean {
  if (value === true) return true
  if (Array.isArray(value)) return value.some(hasTrue)
  if (typeof value === 'object' && value !== null) return Object.values(value).some(hasTrue)
  return false
}

function getPath(source: unknown, path: string): unknown {
  return path.split('.').reduce<unknown>((node, key) => (node && typeof node === 'object' ? (node as Record<string, unknown>)[key] : undefined), source)
}

function firstErrorField(errors: FieldErrors<CompanySettingsForm>): SettingsField | null {
  return SETTINGS_FIELDS.find((field) => getPath(errors, field) !== undefined) ?? null
}

function isSection(value: string | null): value is SettingsSection {
  return value !== null && (SETTINGS_SECTIONS as readonly string[]).includes(value)
}

type Notice =
  | { kind: 'success' }
  | { kind: 'error'; message: string }
  | { kind: 'conflict' }
  | { kind: 'uncertain' }

type SettingsFormProps = { companyId: number; initial: CompanySettingsBody; canUpdate: boolean }

function SettingsForm({ companyId, initial, canUpdate }: SettingsFormProps) {
  const [searchParams, setSearchParams] = useSearchParams()
  const sectionParam = searchParams.get('section')
  const section: SettingsSection = isSection(sectionParam) ? sectionParam : 'general'

  const { refetch } = useGetCompanySettingsQuery(companyId)
  const [updateSettings, { isLoading: isSaving }] = useUpdateCompanySettingsMutation()
  const [version, setVersion] = useState(initial.version)
  const [notice, setNotice] = useState<Notice | null>(null)
  const [reloading, setReloading] = useState(false)
  // Los campos empiezan deshabilitados: "Editar" los habilita y guardar (o cancelar) los vuelve a bloquear.
  const [editing, setEditing] = useState(false)
  // Candado síncrono contra el doble envío: `isSaving` cambia en el siguiente render.
  const submitting = useRef(false)

  const { register, control, handleSubmit, reset, setError, setFocus, formState } =
    useForm<CompanySettingsForm, unknown, CompanySettingsFormOutput>({
      resolver: zodResolver(companySettingsSchema),
      defaultValues: toFormValues(initial),
      // Las secciones ocultas siguen montadas, pero un campo oculto no se puede enfocar: el foco lo gestiona
      // `requestFocus` después de abrir su subpestaña.
      shouldFocusError: false,
      shouldUnregister: false,
    })
  const { errors, dirtyFields, isDirty } = formState

  // --- Subpestañas y foco ---
  // Campo por enfocar cuando su subpestaña sea visible; `focusRequest` vuelve a disparar el efecto aunque la
  // subpestaña ya estuviera abierta.
  const pendingFocus = useRef<SettingsField | null>(null)
  const [focusRequest, setFocusRequest] = useState(0)

  function selectSection(next: SettingsSection) {
    setSearchParams((params) => {
      params.set('section', next)
      return params
    }, { replace: true })
  }

  /** Abre la subpestaña del campo y lo enfoca cuando ya es visible. */
  function requestFocus(field: SettingsField) {
    pendingFocus.current = field
    selectSection(sectionOf(field))
    setFocusRequest((n) => n + 1)
  }

  useEffect(() => {
    const field = pendingFocus.current
    if (field && sectionOf(field) === section) {
      pendingFocus.current = null
      setFocus(field)
    }
  }, [focusRequest, section, setFocus])

  // --- Aviso al salir con cambios ---
  // Solo al cambiar de ruta: cambiar de subpestaña (`?section=`) no descarta nada.
  const blocker = useBlocker(({ currentLocation, nextLocation }) =>
    isDirty && currentLocation.pathname !== nextLocation.pathname)

  // --- Guardar ---
  async function reloadCurrent() {
    setReloading(true)
    try {
      const fresh = await refetch()
      if (fresh.data) {
        reset(toFormValues(fresh.data))
        setVersion(fresh.data.version)
        return true
      }
      setNotice({ kind: 'error', message: getErrorMessage(fresh.error) })
      return false
    } finally {
      setReloading(false)
    }
  }

  function handleSaveError(error: unknown) {
    if (!isApiError(error)) {
      setNotice({ kind: 'error', message: getErrorMessage(error) })
      return
    }
    if (error.status === 409) {
      setNotice({ kind: 'conflict' })
      return
    }
    if (error.status === 403) {
      setNotice({ kind: 'error', message: MESSAGES.forbidden })
      return
    }
    if (isUncertainWrite(error)) {
      // No se reintenta: pudo confirmarse. Se muestra lo que hay en el servidor para que el usuario lo verifique.
      setNotice({ kind: 'uncertain' })
      void reloadCurrent()
      return
    }
    const assigned: SettingsField[] = []
    const collect: UseFormSetError<CompanySettingsForm> = (name, fieldError) => {
      assigned.push(name as SettingsField)
      setError(name, fieldError)
    }
    const rest = applyServerErrors(error, collect, SETTINGS_FIELDS)
    const first = SETTINGS_FIELDS.find((field) => assigned.includes(field))
    if (first) requestFocus(first)
    if (rest) setNotice({ kind: 'error', message: rest })
  }

  const onValid = async (values: CompanySettingsFormOutput) => {
    if (submitting.current) return
    submitting.current = true
    setNotice(null)
    try {
      const saved = await updateSettings({ companyId, body: { ...values, version } }).unwrap()
      reset(toFormValues(saved))
      setVersion(saved.version)
      setEditing(false)
      setNotice({ kind: 'success' })
    } catch (error) {
      handleSaveError(error)
    } finally {
      submitting.current = false
    }
  }

  function startEditing() {
    setNotice(null)
    setEditing(true)
  }

  /** Descarta los cambios de todas las subpestañas y vuelve a los últimos valores cargados o guardados. */
  function cancelEditing() {
    reset()
    setNotice(null)
    setEditing(false)
  }

  const onInvalid = (formErrors: FieldErrors<CompanySettingsForm>) => {
    setNotice(null)
    const first = firstErrorField(formErrors)
    if (first) requestFocus(first)
  }

  /** Los prefijos se pasan a mayúsculas mientras se escriben, conservando la posición del cursor. */
  function upperCase(name: 'documents.quotePrefix' | 'documents.receiptPrefix') {
    const registration = register(name)
    return {
      ...registration,
      onChange: (event: ChangeEvent<HTMLInputElement>) => {
        const input = event.target
        const upper = input.value.toUpperCase()
        if (upper !== input.value) {
          const { selectionStart, selectionEnd } = input
          input.value = upper
          input.setSelectionRange(selectionStart, selectionEnd)
        }
        return registration.onChange(event)
      },
    }
  }

  const numeric = { setValueAs: (value: unknown) => (value === '' || value == null ? Number.NaN : Number(value)) }
  const err = (field: SettingsField) => (getPath(errors, field) as { message?: string } | undefined)?.message
  const sectionProps = (s: SettingsSection) => ({ hidden: s !== section, 'data-section': s })

  // Subpestañas con las píldoras de las pestañas principales; el punto marca errores (rojo) o cambios (azul).
  const subtabs: TabItem[] = SETTINGS_SECTIONS.map((s) => {
    const withErrors = errors[s] !== undefined
    const withChanges = hasTrue(dirtyFields[s])
    const suffix = `${withErrors ? ' (con errores)' : ''}${withChanges ? ' (con cambios sin guardar)' : ''}`
    return {
      to: `?section=${s}`,
      label: SECTION_LABELS[s],
      active: s === section,
      replace: true,
      ariaLabel: suffix ? `${SECTION_LABELS[s]}${suffix}` : undefined,
      marker: withErrors || withChanges
        ? <span className={`${styles.dot} ${withErrors ? styles.dotError : styles.dotDirty}`} aria-hidden="true" />
        : undefined,
    }
  })

  const checkbox = (label: string, name: 'inventory.lowStockAlert' | 'inventory.blockSalesWithoutStock' | 'documents.showLogo' | 'documents.showContact' | 'documents.emailInvoiceOnIssue') => (
    <label className={styles.checkLabel}>
      {label}
      <input type="checkbox" {...register(name)} />
    </label>
  )

  return (
    <>
      <Tabs label="Configuración" items={subtabs}>
        <form className={styles.form} onSubmit={(event) => void handleSubmit(onValid, onInvalid)(event)} noValidate>
          <fieldset className={styles.fieldset} disabled={!canUpdate || !editing || reloading}>
            <section {...sectionProps('general')}>
              <h3 className={styles.sectionTitle}>General</h3>
              <div className={styles.grid}>
                <SelectField label="Idioma" required options={LANGUAGE_OPTIONS} error={err('general.language')} {...register('general.language')} />
                {/* El contrato solo admite esta zona: se muestra, pero no se edita. */}
                <TextField label="Zona horaria" placeholder="America/Santo_Domingo" readOnly error={err('general.timezone')} {...register('general.timezone')} />
                <SelectField label="Inicio ejercicio fiscal" required options={FISCAL_YEAR_OPTIONS} error={err('general.fiscalYearStartMonth')}
                  {...register('general.fiscalYearStartMonth', numeric)} />
                <SelectField label="Formato de fecha" required options={DATE_FORMAT_OPTIONS} error={err('general.dateFormat')} {...register('general.dateFormat')} />
                <SelectField label="Decimales" required options={QUANTITY_DECIMALS_OPTIONS} error={err('general.quantityDecimals')}
                  {...register('general.quantityDecimals', numeric)} />
              </div>
            </section>

            <section {...sectionProps('fiscal')}>
              <h3 className={styles.sectionTitle}>Fiscal</h3>
              <div className={styles.grid}>
                <SelectField label="Tasa general ITBIS" required options={ITBIS_OPTIONS} error={err('fiscal.itbisRate')} {...register('fiscal.itbisRate')} />
                <SelectField label="Modalidad de facturación" required options={INVOICING_OPTIONS} error={err('fiscal.invoicingMode')} {...register('fiscal.invoicingMode')} />
                <fieldset className={styles.choices}>
                  <legend>Comprobantes autorizados</legend>
                  {RECEIPT_TYPES.map((type) => (
                    <CheckboxField key={type} label={`${type} · ${RECEIPT_TYPE_LABELS[type]}`} value={type} {...register('fiscal.enabledReceiptTypes')} />
                  ))}
                  {err('fiscal.enabledReceiptTypes') && <p className={styles.choicesError} role="alert">{err('fiscal.enabledReceiptTypes')}</p>}
                </fieldset>
              </div>
            </section>

            <section {...sectionProps('finance')}>
              <h3 className={styles.sectionTitle}>Finanzas</h3>
              <div className={styles.grid}>
                <TextField label="Fecha de apertura" type="date" error={err('finance.openingDate')}
                  {...register('finance.openingDate', { setValueAs: (value: unknown) => (value === '' || value == null ? null : value) })} />
                {(['openingCash', 'openingPettyCash', 'openingBank', 'openingCardsReceivable'] as const).map((name) => (
                  <Controller key={name} control={control} name={`finance.${name}`} render={({ field, fieldState }) => (
                    <MoneyInput label={MONEY_LABELS[name]} showPrefix={false} name={field.name} value={field.value}
                      onChange={field.onChange} onBlur={field.onBlur} ref={field.ref} error={fieldState.error?.message} />
                  )} />
                ))}
                <SelectField label="Plazo habitual de crédito" required options={creditTermOptions(initial.finance.defaultCreditTermDays)}
                  error={err('finance.defaultCreditTermDays')} {...register('finance.defaultCreditTermDays', numeric)} />
              </div>
              <p className={styles.note}>{FINANCE_NOTE}</p>
            </section>

            <section {...sectionProps('inventory')}>
              <h3 className={styles.sectionTitle}>Inventario</h3>
              <div className={styles.grid}>
                <TextField label="Almacén principal" placeholder="Ej.: Almacén central" error={err('inventory.mainWarehouseName')} {...register('inventory.mainWarehouseName')} />
                <SelectField label="Método de valoración" required options={VALUATION_OPTIONS} error={err('inventory.valuationMethod')}
                  {...register('inventory.valuationMethod')} />
                {checkbox('Avisar existencia mínima', 'inventory.lowStockAlert')}
                {checkbox('Impedir ventas sin existencias', 'inventory.blockSalesWithoutStock')}
              </div>
            </section>

            <section {...sectionProps('documents')}>
              <h3 className={styles.sectionTitle}>Documentos</h3>
              <div className={styles.grid}>
                <TextField label="Nombre en facturas" placeholder="Ej.: Ferretería El Progreso" error={err('documents.invoiceDisplayName')} {...register('documents.invoiceDisplayName')} />
                <TextField label="Pie de factura" placeholder="Ej.: Gracias por su compra" error={err('documents.invoiceFooter')} {...register('documents.invoiceFooter')} />
                <TextField label="Prefijo cotizaciones" required placeholder="Ej.: COT" autoCapitalize="characters" spellCheck={false}
                  error={err('documents.quotePrefix')} {...upperCase('documents.quotePrefix')} />
                <TextField label="Prefijo recibos" required placeholder="Ej.: REC" autoCapitalize="characters" spellCheck={false}
                  error={err('documents.receiptPrefix')} {...upperCase('documents.receiptPrefix')} />
                {checkbox('Mostrar logo', 'documents.showLogo')}
                {checkbox('Mostrar contacto', 'documents.showContact')}
                {checkbox('Enviar factura por correo al emitir', 'documents.emailInvoiceOnIssue')}
                <InvoiceEmailPlanNote companyId={companyId} />
              </div>
            </section>
          </fieldset>

          {notice?.kind === 'success' && <Alert variant="success">{MESSAGES.saved}</Alert>}
          {notice?.kind === 'error' && <Alert variant="error">{notice.message}</Alert>}
          {notice?.kind === 'uncertain' && <Alert variant="error">{MESSAGES.uncertain}</Alert>}
          {notice?.kind === 'conflict' && (
            <Alert variant="error">
              <p>{MESSAGES.conflict}</p>
              <div className={styles.alertActions}>
                <Button variant="secondary" loading={reloading} onClick={() => {
                  void reloadCurrent().then((ok) => { if (ok) setNotice(null) })
                }}>Cargar la versión actual</Button>
                <Button variant="secondary" disabled={reloading} onClick={() => setNotice(null)}>Seguir editando</Button>
              </div>
            </Alert>
          )}

          {canUpdate && (
            <Actions>
              {editing ? (
                <>
                  <Button key="cancel" type="button" variant="secondary" disabled={isSaving || reloading} onClick={cancelEditing}>
                    Cancelar
                  </Button>
                  <Button key="save" type="submit" loading={isSaving} loadingText="Guardando…" disabled={reloading}>
                    Guardar configuración
                  </Button>
                </>
              ) : (
                <Button key="edit" type="button" disabled={reloading} onClick={startEditing}>Editar</Button>
              )}
            </Actions>
          )}
        </form>
      </Tabs>

      <ConfirmDialog open={blocker.state === 'blocked'} title="¿Descartar los cambios?"
        description="Tienes cambios sin guardar en la configuración. Si sales, se perderán."
        confirmLabel="Descartar cambios" cancelLabel="Seguir editando" danger
        onConfirm={() => blocker.proceed?.()} onCancel={() => blocker.reset?.()} />
    </>
  )
}

/** Etiquetas de la maqueta: la moneda va en el texto, no dentro del campo. */
const MONEY_LABELS = {
  openingCash: 'Caja general (RD$)',
  openingPettyCash: 'Caja chica (RD$)',
  openingBank: 'Banco (RD$)',
  openingCardsReceivable: 'Tarjetas por liquidar (RD$)',
} as const
