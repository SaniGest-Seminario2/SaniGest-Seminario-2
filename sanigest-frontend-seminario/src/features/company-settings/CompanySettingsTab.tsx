import { zodResolver } from '@hookform/resolvers/zod'
import { useEffect, useRef, useState, type ChangeEvent } from 'react'
import { useForm, type FieldErrors, type UseFormSetError } from 'react-hook-form'
import { Link, useBlocker, useSearchParams } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { NoAccessPage, NotFoundPage } from '@/pages/pages'
import { getErrorMessage, isApiError, isUncertainWrite } from '@/shared/api'
import { featureFlags } from '@/shared/config/env'
import { StrongText } from '@/shared/components/StrongText'
import { applyServerErrors } from '@/shared/forms/applyServerErrors'
import {
  Actions, Alert, Button, CheckboxField, ConfirmDialog, Panel, SelectField, Spinner, Tabs, TextField, type TabItem,
} from '@/shared/ui'
import { InvoiceEmailPlanNote } from '@/features/subscription/InvoiceEmailPlanNote'
import { translator } from '@/shared/i18n'
import { useGetCompanySettingsQuery, useUpdateCompanySettingsMutation } from './api/companySettingsApi'
import { MESSAGES } from './model/messages'
import {
  creditTermOptions, FISCAL_YEAR_OPTIONS, INVOICING_OPTIONS, ITBIS_OPTIONS, LANGUAGE_HINT, LANGUAGE_OPTIONS,
  QUANTITY_DECIMALS_OPTIONS, RECEIPT_TYPE_LABELS,
} from './model/options'
import {
  companySettingsSchema, sectionOf, SETTINGS_FIELDS, toFormValues, type CompanySettingsForm,
  type CompanySettingsFormOutput, type SettingsField,
} from './model/schema'
import { useCompanySettingsAccess } from './model/settingsAccess'
import { RECEIPT_TYPES, SECTION_LABELS, SETTINGS_SECTIONS, type CompanySettingsBody, type SettingsSection } from './model/types'
import styles from './CompanySettingsTab.module.css'

const t = translator('company')
const common = translator('common')
const doc = translator('documents')

const TIMEZONE = 'America/Santo_Domingo'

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
    content = <Spinner label={t('loading')} />
  } else if (isApiError(error) && error.status === 404) {
    // Contrato propuesto: hasta que el backend lo implemente, el gateway responde 404.
    content = <Alert variant="info">{MESSAGES.notAvailable}</Alert>
  } else if (error || !data) {
    content = (
      <Alert variant="error">
        <p>{getErrorMessage(error)}</p>
        <Button variant="link" onClick={() => void refetch()}>{common('retry')}</Button>
      </Alert>
    )
  } else {
    // La `key` remonta el formulario si cambia la empresa: nunca se mezclan datos de dos empresas.
    content = <SettingsForm key={companyId} companyId={companyId} initial={data} canUpdate={canUpdate} />
  }

  return (
    <Panel className={styles.panel}>
      <h2>{t('title')}</h2>
      <p className={styles.muted}>{t('description')}</p>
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

  const { register, handleSubmit, reset, setError, setFocus, formState } =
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
    const name = { section: SECTION_LABELS[s] }
    return {
      to: `?section=${s}`,
      label: SECTION_LABELS[s],
      active: s === section,
      replace: true,
      ariaLabel: withErrors ? t(withChanges ? 'tabBoth' : 'tabErrors', name) : withChanges ? t('tabChanges', name) : undefined,
      marker: withErrors || withChanges
        ? <span className={`${styles.dot} ${withErrors ? styles.dotError : styles.dotDirty}`} aria-hidden="true" />
        : undefined,
    }
  })

  const checkbox = (label: string, name: 'inventory.lowStockAlert' | 'documents.showContact' | 'documents.emailInvoiceOnIssue') => (
    <label className={styles.checkLabel}>
      {label}
      <input type="checkbox" {...register(name)} />
    </label>
  )

  return (
    <>
      <Tabs label={t('settings')} variant="pills" items={subtabs}>
        <form className={styles.form} onSubmit={(event) => void handleSubmit(onValid, onInvalid)(event)} noValidate>
          <fieldset className={styles.fieldset} disabled={!canUpdate || !editing || reloading}>
            <section {...sectionProps('general')}>
              <h3 className={styles.sectionTitle}>{t('general')}</h3>
              <div className={styles.grid}>
                <SelectField label={t('language')} hint={LANGUAGE_HINT} required options={LANGUAGE_OPTIONS} error={err('general.language')} {...register('general.language')} />
                {/* El contrato solo admite esta zona: se muestra, pero no se edita. */}
                <TextField label={t('timezone')} placeholder={TIMEZONE} readOnly error={err('general.timezone')} {...register('general.timezone')} />
                <SelectField label={t('fiscalYearStart')} required options={FISCAL_YEAR_OPTIONS} error={err('general.fiscalYearStartMonth')}
                  {...register('general.fiscalYearStartMonth', numeric)} />
                <SelectField label={t('decimals')} required options={QUANTITY_DECIMALS_OPTIONS} error={err('general.quantityDecimals')}
                  {...register('general.quantityDecimals', numeric)} />
              </div>
            </section>

            <section {...sectionProps('fiscal')}>
              <h3 className={styles.sectionTitle}>{t('fiscal')}</h3>
              <div className={styles.grid}>
                <SelectField label={t('itbisRate')} required options={ITBIS_OPTIONS} error={err('fiscal.itbisRate')} {...register('fiscal.itbisRate')} />
                <SelectField label={t('invoicingMode')} required options={INVOICING_OPTIONS} error={err('fiscal.invoicingMode')} {...register('fiscal.invoicingMode')} />
                <fieldset className={styles.choices}>
                  <legend>{t('receiptTypes')}</legend>
                  {RECEIPT_TYPES.map((type) => (
                    <CheckboxField key={type} label={`${type} · ${RECEIPT_TYPE_LABELS[type]}`} value={type} {...register('fiscal.enabledReceiptTypes')} />
                  ))}
                  {err('fiscal.enabledReceiptTypes') && <p className={styles.choicesError} role="alert">{err('fiscal.enabledReceiptTypes')}</p>}
                </fieldset>
              </div>
              <p className={styles.note}>{t('receiptsNote')}</p>
            </section>

            <section {...sectionProps('finance')}>
              <h3 className={styles.sectionTitle}>{t('finance')}</h3>
              <div className={styles.grid}>
                <SelectField label={t('creditTerm')} required options={creditTermOptions(initial.finance.defaultCreditTermDays)}
                  error={err('finance.defaultCreditTermDays')} {...register('finance.defaultCreditTermDays', numeric)} />
              </div>
              <p className={styles.note}>
                <StrongText as={(text) => <Link to="/movements">{text}</Link>}>{t('openingNote')}</StrongText>
              </p>
            </section>

            <section {...sectionProps('inventory')}>
              <h3 className={styles.sectionTitle}>{doc('inventory')}</h3>
              <div className={styles.grid}>
                {checkbox(t('lowStock'), 'inventory.lowStockAlert')}
              </div>
              <p className={styles.note}>{t('stockNote')}</p>
            </section>

            <section {...sectionProps('documents')}>
              <h3 className={styles.sectionTitle}>{t('documents')}</h3>
              <div className={styles.grid}>
                <TextField label={t('displayName')} placeholder={t('displayNameExample')} error={err('documents.invoiceDisplayName')} {...register('documents.invoiceDisplayName')} />
                <TextField label={t('footer')} placeholder={t('footerExample')} error={err('documents.invoiceFooter')} {...register('documents.invoiceFooter')} />
                <TextField label={t('quotePrefix')} required placeholder={t('quotePrefixExample')} autoCapitalize="characters" spellCheck={false}
                  error={err('documents.quotePrefix')} {...upperCase('documents.quotePrefix')} />
                <TextField label={t('receiptPrefix')} required placeholder={t('receiptPrefixExample')} autoCapitalize="characters" spellCheck={false}
                  error={err('documents.receiptPrefix')} {...upperCase('documents.receiptPrefix')} />
                {checkbox(t('showContact'), 'documents.showContact')}
                {checkbox(t('emailInvoice'), 'documents.emailInvoiceOnIssue')}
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
                }}>{common('loadCurrentVersion')}</Button>
                <Button variant="secondary" disabled={reloading} onClick={() => setNotice(null)}>{common('keepEditing')}</Button>
              </div>
            </Alert>
          )}

          {canUpdate && (
            <Actions>
              {editing ? (
                <>
                  <Button key="cancel" type="button" variant="secondary" disabled={isSaving || reloading} onClick={cancelEditing}>
                    {common('cancel')}
                  </Button>
                  <Button key="save" type="submit" loading={isSaving} loadingText={common('saving')} disabled={reloading}>
                    {t('save')}
                  </Button>
                </>
              ) : (
                <Button key="edit" type="button" disabled={reloading} onClick={startEditing}>{common('edit')}</Button>
              )}
            </Actions>
          )}
        </form>
      </Tabs>

      <ConfirmDialog open={blocker.state === 'blocked'} title={common('discardTitle')}
        description={t('discardText')}
        confirmLabel={t('discardChanges')} cancelLabel={common('keepEditing')} danger
        onConfirm={() => blocker.proceed?.()} onCancel={() => blocker.reset?.()} />
    </>
  )
}
