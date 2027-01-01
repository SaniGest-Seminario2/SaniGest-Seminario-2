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
import { MAX_ROWS, quoted, templateSheets } from '@/services/data-import/columns'
import { checkFile, importRows, type CheckedFile, type CheckedRow, type ImportSpec, type SendRows } from '@/services/data-import/importer'
import { FILE_LABEL, CHOOSE, CHOOSE_ANOTHER, INTERRUPTED } from '@/constants/dataImport'

const t = translator('imports')
const common = translator('common')
const FORBIDDEN = t('forbidden')
const UNREADABLE = t('unreadable')
const SHOWN_ROWS = 100
const number = new Intl.NumberFormat(locale)

type Noun = { singular: string; plural: string }
const count = (n: number, { singular, plural }: Noun) => `${number.format(n)} ${n === 1 ? singular : plural}`

type ImportPageProps<F extends string, T> = {
  title: string
  noun: Noun
  /** List to return to; absent if the person cannot see it. */
  listPath?: string
  spec: ImportSpec<F, T>
  /** Columns of the file that are shown when reviewing it, besides the result. */
  preview: readonly F[]
  /** What is recorded and what is needed beforehand. */
  note?: ReactNode
  send: SendRows<T>
}

type State<F extends string, T> =
  | { step: 'choose' }
  | { step: 'checking'; fileName: string }
  | { step: 'review' | 'importing' | 'done'; fileName: string; file: CheckedFile<F, T> }

/** Import from Excel: choose the file, review what will be recorded and confirm. Nothing is saved before confirming. */
export function ImportPage<F extends string, T>({ title, noun, listPath, spec, preview, note, send }: ImportPageProps<F, T>) {
  const leave = useLeaveForm(listPath ?? '/')
  const [state, setState] = useState<State<F, T>>({ step: 'choose' })
  const [problem, setProblem] = useState<string | null>(null)
  const [sent, setSent] = useState(0)
  const input = useRef<HTMLInputElement>(null)
  const busy = state.step === 'checking' || state.step === 'importing'

  async function onFile(event: ChangeEvent<HTMLInputElement>) {
    const chosen = event.target.files?.[0]
    // Empty, so that choosing the same file again, already corrected, reads it again.
    event.target.value = ''
    if (!chosen) return
    setProblem(null)
    setState({ step: 'checking', fileName: chosen.name })
    try {
      setState({ step: 'review', fileName: chosen.name, file: await checkFile(chosen, spec, send) })
    } catch (error) {
      setState({ step: 'choose' })
      setProblem(checkError(error))
    }
  }

  async function confirm(fileName: string, file: CheckedFile<F, T>) {
    setProblem(null)
    setSent(0)
    setState({ step: 'importing', fileName, file })
    try {
      await importRows(file.rows, spec, send, setSent)
      setState({ step: 'done', fileName, file })
    } catch (error) {
      setState({ step: 'review', fileName, file })
      setProblem(`${getErrorMessage(error, { 403: FORBIDDEN })} ${INTERRUPTED}`)
    }
  }

  const template = () => downloadFile(t('templateFile', { what: noun.plural.replaceAll(' ', '-') }),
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
        {'file' in state && state.step !== 'done' && <Review {...state} columns={spec.columns} preview={preview} noun={noun} />}
        {'file' in state && state.step === 'done' && <Done rows={state.file.rows} noun={noun} />}
        <FormNotice>{problem && <Alert variant="error">{problem}</Alert>}</FormNotice>
        {state.step === 'importing' && (
          <p role="status">{t('progress', { sent: number.format(sent), total: count(news(state.file), noun) })}</p>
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
                  {news(state.file) > 0 && (
                    <Button loading={state.step === 'importing'} loadingText={t('importing')}
                      onClick={() => void confirm(state.fileName, state.file)}>{t('importWhat', { what: count(news(state.file), noun) })}</Button>
                  )}
                </>
              ) : (
                <>
                  <Button variant="secondary" disabled={busy} onClick={template}>{t('downloadTemplate')}</Button>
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
const total = <F extends string, T>(rows: readonly CheckedRow<F, T>[], status: CheckedRow<F, T>['status']) =>
  rows.filter((row) => row.status === status).length
const news = <F extends string, T>(file: CheckedFile<F, T>) => total(file.rows, 'new')

function templateStep<F extends string, T>({ columns }: ImportSpec<F, T>): string {
  const names = columns.filter((c) => c.required).map((c) => quoted(c.header))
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
  noun: Noun
}
const ORDER = { error: 0, new: 1, existing: 2 } as const

/** The errors first: it is what must be corrected. */
function Review<F extends string, T>({ fileName, file: { rows, ignored }, columns, preview, noun }: ReviewProps<F, T>) {
  const errors = total(rows, 'error')
  const existing = total(rows, 'existing')
  const sorted = [...rows].sort((a, b) => ORDER[a.status] - ORDER[b.status]).slice(0, SHOWN_ROWS)
  const table: Column<CheckedRow<F, T>>[] = [
    { key: 'number', header: t('row'), render: (row) => row.number },
    ...columns.filter((c) => preview.includes(c.field)).map(({ field, header, options, show }) => ({
      key: field, header,
      render: ({ values }: CheckedRow<F, T>) => options?.find((o) => o.value === values[field])?.label ?? ((show ? show(values[field]) : values[field]) || '—'),
    })),
    { key: 'result', header: t('result'), render: (row) => <Result row={row} /> },
  ]
  return (
    <>
      <h2>{t('reviewTitle')}</h2>
      <p className={styles.file}>{fileName}</p>
      <ul className={styles.summary}>
        <li><StrongText>{t('toAdd', { what: count(total(rows, 'new'), noun) })}</StrongText></li>
        {existing > 0 && <li><StrongText>{t('existing', { count: existing, number: number.format(existing) })}</StrongText></li>}
        {errors > 0 && <li><StrongText>{t('withErrors', { count: errors, number: number.format(errors) })}</StrongText></li>}
      </ul>
      {ignored.length > 0 && <Alert>{t('ignored', { columns: ignored.join(', ') })}</Alert>}
      <DataTable caption={t('content')} columns={table} rows={sorted} rowKey={(row) => String(row.number)}
        footer={rows.length > SHOWN_ROWS && <p className={styles.more}>{t('shownRows', { shown: SHOWN_ROWS, total: number.format(rows.length) })}</p>} />
    </>
  )
}

function Result<F extends string, T>({ row }: { row: CheckedRow<F, T> }) {
  if (row.status !== 'error') return row.status === 'new' ? t('willAdd') : <span className={styles.muted}>{t('alreadyExists')}</span>
  return (
    <ul className={styles.errors}>
      {row.errors.map(({ column, message }) => <li key={column}><strong>{column}:</strong> {message}</li>)}
    </ul>
  )
}

/** After completing, all the new ones are recorded, even if some batch had to be repeated. */
function Done<F extends string, T>({ rows, noun }: { rows: readonly CheckedRow<F, T>[]; noun: Noun }) {
  const errors = total(rows, 'error')
  const done = total(rows, 'new')
  return (
    <>
      <Alert variant="success">{t('added', { count: done, what: count(done, noun) })}</Alert>
      {errors > 0 && (
        <p className={styles.pending}>
          {t('pending', { count: errors, number: number.format(errors) })}
        </p>
      )}
    </>
  )
}
