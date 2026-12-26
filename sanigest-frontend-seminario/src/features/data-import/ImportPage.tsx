import { useRef, useState, type ChangeEvent, type ReactNode } from 'react'
import { getErrorMessage } from '@/shared/api'
import { FormNotice } from '@/shared/components/FormNotice'
import { useLeaveForm } from '@/shared/hooks/useLeaveForm'
import { downloadFile } from '@/shared/lib/download'
import { XLSX_TYPE, writeXlsx } from '@/shared/lib/xlsx/writeXlsx'
import { XlsxError } from '@/shared/lib/xlsx/zip'
import { Actions, Alert, Button, DataTable, LinkButton, PageHeader, Panel, type Column } from '@/shared/ui'
import styles from './ImportPage.module.css'
import { MAX_ROWS, templateSheets } from './model/columns'
import { checkFile, importRows, type CheckedFile, type CheckedRow, type ImportSpec, type SendRows } from './model/importer'

export const FILE_LABEL = 'Archivo de Excel'
export const CHOOSE = 'Elegir archivo'
export const CHOOSE_ANOTHER = 'Elegir otro archivo'
export const INTERRUPTED = 'La importación se interrumpió y parte del archivo pudo quedar registrada. Vuelve a pulsar el botón para '
  + 'completarla: lo que ya se registró no se duplica.'
const FORBIDDEN = 'No tienes permiso para registrar estos datos en la empresa.'
const UNREADABLE = 'No pudimos leer el archivo. Guárdalo de nuevo en Excel e inténtalo otra vez.'
const SHOWN_ROWS = 100
const number = new Intl.NumberFormat('es-DO')

type Noun = { singular: string; plural: string }
const count = (n: number, { singular, plural }: Noun) => `${number.format(n)} ${n === 1 ? singular : plural}`

type ImportPageProps<F extends string, T> = {
  title: string
  noun: Noun
  /** Listado al que se vuelve; ausente si la persona no puede verlo. */
  listPath?: string
  spec: ImportSpec<F, T>
  /** Columnas del archivo que se muestran al revisarlo, además del resultado. */
  preview: readonly F[]
  /** Qué se registra y qué hace falta antes. */
  note?: ReactNode
  send: SendRows<T>
}

type State<F extends string, T> =
  | { step: 'choose' }
  | { step: 'checking'; fileName: string }
  | { step: 'review' | 'importing' | 'done'; fileName: string; file: CheckedFile<F, T> }

/** Importación desde Excel: elegir el archivo, revisar qué se registrará y confirmar. Nada se guarda antes de confirmar. */
export function ImportPage<F extends string, T>({ title, noun, listPath, spec, preview, note, send }: ImportPageProps<F, T>) {
  const leave = useLeaveForm(listPath ?? '/')
  const [state, setState] = useState<State<F, T>>({ step: 'choose' })
  const [problem, setProblem] = useState<string | null>(null)
  const [sent, setSent] = useState(0)
  const input = useRef<HTMLInputElement>(null)
  const busy = state.step === 'checking' || state.step === 'importing'

  async function onFile(event: ChangeEvent<HTMLInputElement>) {
    const chosen = event.target.files?.[0]
    // Vacío, para que elegir de nuevo el mismo archivo ya corregido vuelva a leerlo.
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

  const template = () => downloadFile(`plantilla-${noun.plural.replaceAll(' ', '-')}.xlsx`,
    new Blob([writeXlsx(templateSheets(capitalize(noun.plural), spec.columns))], { type: XLSX_TYPE }))
  const chooseButton = (variant: 'primary' | 'secondary', text: string) => (
    <Button variant={variant} disabled={state.step === 'importing'} loading={state.step === 'checking'} loadingText="Revisando el archivo…"
      onClick={() => input.current?.click()}>{text}</Button>
  )

  return (
    <>
      <PageHeader title={title} description="Registra de una vez los datos que ya tienes en una hoja de cálculo." />
      <input ref={input} type="file" hidden accept={`.xlsx,${XLSX_TYPE}`} aria-label={FILE_LABEL} disabled={busy}
        onChange={(event) => void onFile(event)} />
      <Panel className={styles.panel}>
        {(state.step === 'choose' || state.step === 'checking') && (
          <>
            <h2>Prepara tu archivo</h2>
            {note && <p className={styles.note}>{note}</p>}
            <ol className={styles.steps}>
              <li>Descarga la plantilla y rellénala: su segunda hoja explica cada columna. También sirve tu propio listado si
                tiene {requiredNames(spec)}.</li>
              <li>Elige el archivo (.xlsx, hasta {number.format(MAX_ROWS)} filas). Se lee la primera hoja.</li>
              <li>Revisa el resultado y confirma. Hasta entonces no se guarda nada.</li>
            </ol>
          </>
        )}
        {'file' in state && state.step !== 'done' && <Review {...state} columns={spec.columns} preview={preview} noun={noun} />}
        {'file' in state && state.step === 'done' && <Done rows={state.file.rows} noun={noun} />}
        <FormNotice>{problem && <Alert variant="error">{problem}</Alert>}</FormNotice>
        {state.step === 'importing' && (
          <p role="status">Registrando {number.format(sent)} de {count(news(state.file), noun)}…</p>
        )}
        <Actions>
          {state.step === 'done' ? (
            <>
              {chooseButton('secondary', CHOOSE_ANOTHER)}
              {listPath && <LinkButton variant="primary" to={listPath}>Ver {noun.plural}</LinkButton>}
            </>
          ) : (
            <>
              <Button variant="secondary" disabled={busy} onClick={leave}>Cancelar</Button>
              {'file' in state ? (
                <>
                  {chooseButton('secondary', CHOOSE_ANOTHER)}
                  {news(state.file) > 0 && (
                    <Button loading={state.step === 'importing'} loadingText="Importando…"
                      onClick={() => void confirm(state.fileName, state.file)}>Importar {count(news(state.file), noun)}</Button>
                  )}
                </>
              ) : (
                <>
                  <Button variant="secondary" disabled={busy} onClick={template}>Descargar plantilla</Button>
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

function requiredNames<F extends string, T>({ columns }: ImportSpec<F, T>): string {
  const names = columns.filter((c) => c.required).map((c) => `«${c.header}»`)
  return names.length === 1 ? `la columna ${names[0]}` : `las columnas ${new Intl.ListFormat('es').format(names)}`
}

function checkError(error: unknown): string {
  if (error instanceof XlsxError) return error.message
  // Un fallo al abrir el archivo (borrado, sin permiso) no es de la API.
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

/** Los errores primero: es lo que hay que corregir. */
function Review<F extends string, T>({ fileName, file: { rows, ignored }, columns, preview, noun }: ReviewProps<F, T>) {
  const errors = total(rows, 'error')
  const existing = total(rows, 'existing')
  const sorted = [...rows].sort((a, b) => ORDER[a.status] - ORDER[b.status]).slice(0, SHOWN_ROWS)
  const table: Column<CheckedRow<F, T>>[] = [
    { key: 'number', header: 'Fila', render: (row) => row.number },
    ...columns.filter((c) => preview.includes(c.field)).map(({ field, header, options, show }) => ({
      key: field, header,
      render: ({ values }: CheckedRow<F, T>) => options?.find((o) => o.value === values[field])?.label ?? ((show ? show(values[field]) : values[field]) || '—'),
    })),
    { key: 'result', header: 'Resultado', render: (row) => <Result row={row} /> },
  ]
  return (
    <>
      <h2>Revisa antes de importar</h2>
      <p className={styles.file}>{fileName}</p>
      <ul className={styles.summary}>
        <li><strong>{count(total(rows, 'new'), noun)}</strong> por registrar</li>
        {existing > 0 && <li><strong>{number.format(existing)}</strong> ya {existing === 1 ? 'existe' : 'existen'}: no se {existing === 1 ? 'modifica' : 'modifican'}</li>}
        {errors > 0 && <li><strong>{number.format(errors)}</strong> con errores: no se {errors === 1 ? 'importa' : 'importan'}</li>}
      </ul>
      {ignored.length > 0 && <Alert>No reconocimos estas columnas y no se importan: {ignored.join(', ')}.</Alert>}
      <DataTable caption="Contenido del archivo" columns={table} rows={sorted} rowKey={(row) => String(row.number)}
        footer={rows.length > SHOWN_ROWS && <p className={styles.more}>Se muestran {SHOWN_ROWS} de {number.format(rows.length)} filas.</p>} />
    </>
  )
}

function Result<F extends string, T>({ row }: { row: CheckedRow<F, T> }) {
  if (row.status !== 'error') return row.status === 'new' ? 'Por registrar' : <span className={styles.muted}>Ya existe</span>
  return (
    <ul className={styles.errors}>
      {row.errors.map(({ column, message }) => <li key={column}><strong>{column}:</strong> {message}</li>)}
    </ul>
  )
}

/** Tras completarse, todas las nuevas están registradas, aunque hiciera falta repetir algún lote. */
function Done<F extends string, T>({ rows, noun }: { rows: readonly CheckedRow<F, T>[]; noun: Noun }) {
  const errors = total(rows, 'error')
  const done = total(rows, 'new')
  return (
    <>
      <Alert variant="success">{done === 1 ? 'Se registró' : 'Se registraron'} {count(done, noun)}.</Alert>
      {errors > 0 && (
        <p className={styles.pending}>
          {errors === 1 ? 'Quedó 1 fila con errores' : `Quedaron ${number.format(errors)} filas con errores`} sin importar. Corrige el
          archivo e impórtalo de nuevo: lo que ya se registró no se duplica.
        </p>
      )}
    </>
  )
}
