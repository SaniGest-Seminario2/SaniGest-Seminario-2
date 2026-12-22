import { useState, type ReactNode } from 'react'
import type { FieldValues, Path, UseFormSetError } from 'react-hook-form'
import { useNavigate } from 'react-router'
import { isApiError, isUncertainWrite } from '@/shared/api'
import { applyServerErrors } from '@/shared/forms/applyServerErrors'
import { LEAVE_CONFIRMED } from '@/shared/lib/unsavedChanges'
import type { FromList } from '@/shared/lib/recordNavigation'
import { Actions, Alert, Button, LinkButton } from '@/shared/ui'

const FORBIDDEN = 'No tienes permiso para editar este registro.'
const DUPLICATE = 'Ya existe un registro con este documento en la empresa.'
const CONFLICT = 'Otro usuario modificó este registro mientras lo editabas.'
const CONFLICT_UNKNOWN = 'No pudimos guardar por un conflicto. Inténtalo de nuevo.'
const UNCERTAIN = 'No pudimos confirmar si se guardó. Revisa la ficha antes de intentarlo otra vez.'

type Options<Detail, Input extends FieldValues, Output> = {
  /** Consulta del detalle; debe pedirse con `refetchOnMountOrArgChange` para no editar una copia vieja. */
  query: { data?: Detail; isFetching: boolean; fulfilledTimeStamp?: number }
  fields: readonly Path<Input>[]
  /** Campo único por empresa (documento, SKU), donde se muestra el 409 por duplicado. Sin él, todo 409 es de versión. */
  uniqueField?: Path<Input>
  /**
   * Explica un 409 a partir del registro actual del servidor antes que la regla general (p. ej. "ya no es un
   * borrador"); `null` sigue con la regla general.
   */
  explainConflict?: (current: Detail) => ReactNode | null
  /** Aviso ante un 504 en vez del de la ficha. */
  uncertainNotice?: ReactNode
  duplicateMessage?: string
  save: (values: Output, version: number) => Promise<unknown>
  /** Vuelve a pedir el detalle al servidor, sin usar la caché. */
  reload: () => Promise<Detail>
  detailPath: string
  from: FromList
}

/**
 * Edición de un registro con bloqueo optimista. El registro se fija al cargar: un refetch en segundo plano no toca el
 * formulario ni su `version`, que solo cambian con "Cargar la versión actual".
 */
export function useRecordEditor<Detail extends { version: number }, Input extends FieldValues, Output>({
  query, fields, uniqueField, duplicateMessage = DUPLICATE, save, reload, detailPath, from, explainConflict: explainOwn,
  uncertainNotice,
}: Options<Detail, Input, Output>) {
  const navigate = useNavigate()
  const [openedAt] = useState(() => Date.now())
  const [record, setRecord] = useState<Detail | null>(null)
  const [notice, setNotice] = useState<ReactNode>(null)
  const [isGone, setIsGone] = useState(false)

  // Ajuste durante el render: se toma la primera respuesta posterior a abrir la pantalla, nunca la caché previa.
  if (record === null && query.data && !query.isFetching && (query.fulfilledTimeStamp ?? 0) >= openedAt) {
    setRecord(query.data)
  }

  /**
   * El gateway no dice si el 409 es por la versión o por el campo único: se deduce comparando la versión del servidor
   * con la que se cargó.
   */
  async function explainConflict(loaded: Detail, setError: UseFormSetError<Input>) {
    let current: Detail
    try {
      current = await reload()
    } catch {
      setNotice(<Alert variant="error">{CONFLICT_UNKNOWN}</Alert>)
      return
    }
    const own = explainOwn?.(current)
    if (own) {
      setNotice(own)
      return
    }
    if (current.version === loaded.version && uniqueField) {
      setError(uniqueField, { type: 'server', message: duplicateMessage }, { shouldFocus: true })
      return
    }
    setNotice(
      <Alert variant="error">
        <p>{CONFLICT}</p>
        <Actions>
          <Button variant="secondary" onClick={() => setNotice(null)}>Seguir editando</Button>
          <Button onClick={() => { setNotice(null); setRecord(current) }}>Cargar la versión actual</Button>
        </Actions>
      </Alert>,
    )
  }

  async function submit(values: Output, setError: UseFormSetError<Input>): Promise<void> {
    if (record === null) return
    setNotice(null)
    try {
      await save(values, record.version)
    } catch (error) {
      const status = isApiError(error) ? error.status : null
      if (isUncertainWrite(error)) {
        setNotice(uncertainNotice ?? (
          <Alert variant="error">
            <p>{UNCERTAIN}</p>
            <LinkButton to={detailPath} state={from}>Ver ficha</LinkButton>
          </Alert>
        ))
      } else if (status === 409) await explainConflict(record, setError)
      else if (status === 404) setIsGone(true)
      else {
        const message = status === 403 ? FORBIDDEN : applyServerErrors(error, setError, fields)
        setNotice(message && <Alert variant="error">{message}</Alert>)
      }
      return
    }
    // Reemplaza la entrada de la edición: "atrás" desde la ficha no vuelve a un formulario ya guardado.
    void navigate(detailPath, { replace: true, state: { ...from, ...LEAVE_CONFIRMED, saved: true } })
  }

  return { record, notice, isGone, submit, cancel: () => void navigate(detailPath, { replace: true, state: from }) }
}
