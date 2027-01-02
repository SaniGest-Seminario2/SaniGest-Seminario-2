import { useRef, useState, type ChangeEvent, type ReactNode } from 'react'
import { getErrorMessage } from '@/errors/apiError'
import { FormNotice } from '@/components/common/FormNotice'
import { StrongText } from '@/components/common/StrongText'
import { useLeaveForm } from '@/hooks/common/useLeaveForm'
import { language, locale, translator } from '@/shared/i18n'
import { downloadFile } from '@/shared/lib/download'
import { XLSX_TYPE, writeXlsx } from '@/shared/lib/xlsx/writeXlsx'
import { XlsxError } from '@/shared/lib/xlsx/zip'
import { Actions, Alert, Button, DataTable, LinkButton, PageHeader, Panel, type Column } from '@/components/ui'
import styles from './ImportPage.module.css'
import { MAX_ROWS, quoteText, templateSheets } from '@/services/data-import/importColumns'
import { checkFile, importRows, type CheckedFile, type CheckedRow, type ImportSpec, type SendRows } from '@/services/data-import/importFile'
import { FILE_LABEL, CHOOSE, CHOOSE_ANOTHER, INTERRUPTED } from '@/constants/dataImport'

const t = translator('imports')
const common = translator('common')
const FORBIDDEN = t('forbidden')
const UNREADABLE = t('unreadable')
const SHOWN_ROWS = 100
const number = new Intl.NumberFormat(locale)

type ImportNoun = { singular: string; plural: string }
const formatNounCount = (count: number, { singular, plural }: ImportNoun) => `${number.format(count)} ${count === 1 ? singular : plural}`

type ImportPageProps<F extends string, T> = {
  title: string
  noun: ImportNoun
  /** List to return to; absent if the person cannot see it. */
  listPath?: string
  spec: ImportSpec<F, T>
  /** Columns of the file that are shown when reviewing it, besides the result. */
  preview: readonly F[]
  /** What is recorded and what is needed beforehand. */
  note?: ReactNode
  send: SendRows<T>
  /**
   * What can be solved from here before importing, such as creating what the file names and is not registered. `recheck` reads
   * the same file again with what there is now, and shows the problem that remained.
   */
  fix?: (rows: readonly Record<F, string>[], recheck: (spec: ImportSpec<F, T>, problem: string | null) => Promise<void>) => ReactNode
}

type ImportState<F extends string, T> =
  | { step: 'choose' }
  | { step: 'checking'; fileName: string }
  | { step: 'review' | 'importing' | 'done'; fileName: string; source: File; file: CheckedFile<F, T> }

/** Import from Excel: choose the file, review what will be recorded and confirm. Nothing is saved before confirming. */
export function ImportPage<F extends string, T>({ title, noun, listPath, spec, preview, note, send, fix }: ImportPageProps<F, T>) {
  const leave = useLeaveForm(listPath ?? '/')
  const [state, setState] = useState<ImportState<F, T>>({ step: 'choose' })
  const [problem, setProblem] = useState<string | null>(null)
  const [sent, setSent] = useState(0)
  const input = useRef<HTMLInputElement>(null)
  const busy = state.step === 'checking' || state.step === 'importing'

  async function onFile(event: ChangeEvent<HTMLInputElement>) {
    const chosen = event.target.files?.[0]
    // Empty, so that choosing the same file again, already corrected, reads it again.
    event.target.value = ''
    if (!chosen) return
    await check(chosen, spec, null)
  }

  async function check(source: File, currentSpec: ImportSpec<F, T>, pendingProblem: string | null) {
    setProblem(pendingProblem)
    setState({ step: 'checking', fileName: source.name })
    try {
      setState({ step: 'review', fileName: source.name, source, file: await checkFile(source, currentSpec, send) })
    } catch (error) {
      setState({ step: 'choose' })
      setProblem(checkError(error))
    }
  }

  async function confirm({ fileName, source, file }: Extract<ImportState<F, T>, { file: unknown }>) {
    setProblem(null)
    setSent(0)
    setState({ step: 'importing', fileName, source, file })
    try {
      await importRows(file.rows, spec, send, setSent)
      setState({ step: 'done', fileName, source, file })
    } catch (error) {
      setState({ step: 'review', fileName, source, file })
      setProblem(`${getErrorMessage(error, { 403: FORBIDDEN })} ${INTERRUPTED}`)
    }
  }

  const downloadTemplate = () => downloadFile(t('templateFile', { what: noun.plural.replaceAll(' ', '-') }),
    new Blob([writeXlsx(templateSheets(capitalize(noun.plural), spec.columns))], { type: XLSX_TYPE }))
  const chooseButton = (variant: 'primary' | 'secondary', text: string) => (
    <Button variant={variant} disabled={state.step === 'importing'} loading={state.step === 'checking'} loadingText={t('checking')}
      onClick={() => input.current?.click()}>{text}</Button>
  )

  return (
    <>
      <PageHeader title={title} description={t('description')} />
      <input ref={input} type="file" hidden accept={`.xlsx,${XLSX_TYPE}`} aria-label={FILE_LABEL} disabled={busy}
        onChange={(event) => void onFile(event)} />
      <Panel className={styles.panel}>
        {(state.step === 'choose' || state.step === 'checking') && (
          <>
            <h2>{t('prepare')}</h2>
            {note && <p className={styles.note}>{note}</p>}
            <ol className={styles.steps}>
              <li>{templateStep(spec)}</li>
              <li>{t('stepChoose', { max: number.format(MAX_ROWS) })}</li>
              <li>{t('stepReview')}</li>
            </ol>
          </>
        )}
        {'file' in state && state.step !== 'done' && <ImportReview {...state} columns={spec.columns} preview={preview} noun={noun} />}
        {state.step === 'review' && fix?.(state.file.rows.map((row) => row.values), (nextSpec, left) => check(state.source, nextSpec, left))}
        {'file' in state && state.step === 'done' && <ImportDone rows={state.file.rows} noun={noun} />}
        <FormNotice>{problem && <Alert variant="error">{problem}</Alert>}</FormNotice>
        {state.step === 'importing' && (
          <p role="status">{t('progress', { sent: number.format(sent), total: formatNounCount(countNewRows(state.file), noun) })}</p>
        )}
        <Actions>
          {state.step === 'done' ? (
            <>
              {chooseButton('secondary', CHOOSE_ANOTHER)}
              {listPath && <LinkButton variant="primary" to={listPath}>{t('view', { what: noun.plural })}</LinkButton>}
            </>
          ) : (
            <>
              <Button variant="secondary" disabled={busy} onClick={leave}>{common('cancel')}</Button>
              {'file' in state ? (
                <>
                  {chooseButton('secondary', CHOOSE_ANOTHER)}
                  {countNewRows(state.file) > 0 && (
                    <Button loading={state.step === 'importing'} loadingText={t('importing')}
                      onClick={() => void confirm(state)}>{t('importWhat', { what: formatNounCount(countNewRows(state.file), noun) })}</Button>
                  )}
                </>
              ) : (
                <>
                  <Button variant="secondary" disabled={busy} onClick={downloadTemplate}>{t('downloadTemplate')}</Button>
                  {chooseButton('primary', CHOOSE)}
                </>
              )}
            </>
          )}
        </Actions>
      </Panel>
    </>
  )
}

const capitalize = (text: string) => text.charAt(0).toUpperCase() + text.slice(1)
const countRowsWithStatus = <F extends string, T>(rows: readonly CheckedRow<F, T>[], status: CheckedRow<F, T>['status']) =>
  rows.filter((row) => row.status === status).length
const countNewRows = <F extends string, T>(file: CheckedFile<F, T>) => countRowsWithStatus(file.rows, 'new')

function templateStep<F extends string, T>({ columns }: ImportSpec<F, T>): string {
  const names = columns.filter((column) => column.required).map((column) => quoteText(column.header))
  if (names.length === 0) return t('stepTemplateAny')
  return t('stepTemplate', { count: names.length, columns: new Intl.ListFormat(language).format(names) })
}

function checkError(error: unknown): string {
  if (error instanceof XlsxError) return error.message
  // A failure opening the file (deleted, without permission) does not come from the API.
  return error instanceof Error ? UNREADABLE : getErrorMessage(error, { 403: FORBIDDEN })
}

type ReviewProps<F extends string, T> = {
  fileName: string
  file: CheckedFile<F, T>
  columns: ImportSpec<F, T>['columns']
  preview: readonly F[]
  noun: ImportNoun
}
const ORDER = { error: 0, new: 1, existing: 2 } as const

/** The errors first: it is what must be corrected. */
function ImportReview<F extends string, T>({ fileName, file: { rows, ignored }, columns, preview, noun }: ReviewProps<F, T>) {
  const errors = countRowsWithStatus(rows, 'error')
  const existing = countRowsWithStatus(rows, 'existing')
  const sorted = [...rows].sort((left, right) => ORDER[left.status] - ORDER[right.status]).slice(0, SHOWN_ROWS)
  const table: Column<CheckedRow<F, T>>[] = [
    { key: 'number', header: t('row'), render: (row) => row.number },
    ...columns.filter((column) => preview.includes(column.field)).map(({ field, header, options, show }) => ({
      key: field, header,
      render: ({ values }: CheckedRow<F, T>) => options?.find((option) => option.value === values[field])?.label ?? ((show ? show(values[field]) : values[field]) || '—'),
    })),
    { key: 'result', header: t('result'), render: (row) => <RowResult row={row} /> },
  ]
  return (
    <>
      <h2>{t('reviewTitle')}</h2>
      <p className={styles.file}>{fileName}</p>
      <ul className={styles.summary}>
        <li><StrongText>{t('toAdd', { what: formatNounCount(countRowsWithStatus(rows, 'new'), noun) })}</StrongText></li>
        {existing > 0 && <li><StrongText>{t('existing', { count: existing, number: number.format(existing) })}</StrongText></li>}
        {errors > 0 && <li><StrongText>{t('withErrors', { count: errors, number: number.format(errors) })}</StrongText></li>}
      </ul>
      {ignored.length > 0 && <Alert>{t('ignored', { columns: ignored.join(', ') })}</Alert>}
      <DataTable caption={t('content')} columns={table} rows={sorted} rowKey={(row) => String(row.number)}
        footer={rows.length > SHOWN_ROWS && <p className={styles.more}>{t('shownRows', { shown: SHOWN_ROWS, total: number.format(rows.length) })}</p>} />
    </>
  )
}

function RowResult<F extends string, T>({ row }: { row: CheckedRow<F, T> }) {
  if (row.status !== 'error') return row.status === 'new' ? t('willAdd') : <span className={styles.muted}>{t('alreadyExists')}</span>
  return (
    <ul className={styles.errors}>
      {row.errors.map(({ column, message }) => <li key={column}><strong>{column}:</strong> {message}</li>)}
    </ul>
  )
}

/** After completing, all the new ones are recorded, even if some batch had to be repeated. */
function ImportDone<F extends string, T>({ rows, noun }: { rows: readonly CheckedRow<F, T>[]; noun: ImportNoun }) {
  const errors = countRowsWithStatus(rows, 'error')
  const done = countRowsWithStatus(rows, 'new')
  return (
    <>
      <Alert variant="success">{t('added', { count: done, what: formatNounCount(done, noun) })}</Alert>
      {errors > 0 && (
        <p className={styles.pending}>
          {t('pending', { count: errors, number: number.format(errors) })}
        </p>
      )}
    </>
  )
}
