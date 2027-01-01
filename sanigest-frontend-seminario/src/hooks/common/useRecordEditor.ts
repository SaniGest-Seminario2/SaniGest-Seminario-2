import { useState, type ReactNode } from 'react'
import type { FieldValues, Path, UseFormSetError } from 'react-hook-form'
import { useNavigate } from 'react-router'
import { isApiError, isUncertainWrite } from '@/errors/apiError'
import { applyServerErrors } from '@/errors/applyServerErrors'
import { LEAVE_CONFIRMED } from '@/shared/lib/unsavedChanges'
import type { FromList } from '@/shared/lib/recordNavigation'
import { translator } from '@/shared/i18n'

const t = translator('common')

const FORBIDDEN = t('editForbidden')
const DUPLICATE = t('editDuplicate')
const CONFLICT_UNKNOWN = t('editConflictUnknown')

/** Why it was not saved; `components/common/RecordNotice` paints it. */
export type RecordEditorNotice =
  | { kind: 'error'; message: string }
  /** Someone else changed the record: keep what was typed or load theirs. */
  | { kind: 'conflict'; onKeepEditing: () => void; onLoadCurrent: () => void }
  /** It may have been saved: it is checked in the record. */
  | { kind: 'uncertain'; detailPath: string; from: FromList }
  /** The screen's own explanation. */
  | { kind: 'custom'; content: ReactNode }

type RecordEditorOptions<Detail, Input extends FieldValues, Output> = {
  /** The detail's query; it must be requested with `refetchOnMountOrArgChange` so as not to edit an old copy. */
  query: { data?: Detail; isFetching: boolean; fulfilledTimeStamp?: number }
  fields: readonly Path<Input>[]
  /** Field that is unique per company (document, SKU), where the 409 for a duplicate is shown. Without it, every 409 is about the version. */
  uniqueField?: Path<Input>
  /**
   * Explains a 409 from the server's current record before the general rule (e.g. "it is no longer a
   * draft"); `null` goes on with the general rule.
   */
  explainConflict?: (current: Detail) => ReactNode | null
  /** Notice for a 504 instead of the record's. */
  uncertainNotice?: ReactNode
  duplicateMessage?: string
  save: (values: Output, version: number) => Promise<unknown>
  /** Requests the detail from the server again, without using the cache. */
  reload: () => Promise<Detail>
  detailPath: string
  from: FromList
}

/**
 * Edit of a record with optimistic locking. The record is fixed on load: a background refetch touches neither the
 * form nor its `version`, which only change with "Cargar la versión actual".
 */
export function useRecordEditor<Detail extends { version: number }, Input extends FieldValues, Output>({
  query, fields, uniqueField, duplicateMessage = DUPLICATE, save, reload, detailPath, from, explainConflict: explainOwn,
  uncertainNotice,
}: RecordEditorOptions<Detail, Input, Output>) {
  const navigate = useNavigate()
  const [openedAt] = useState(() => Date.now())
  const [record, setRecord] = useState<Detail | null>(null)
  const [notice, setNotice] = useState<RecordEditorNotice | null>(null)
  const [isGone, setIsGone] = useState(false)

  // Adjustment during render: the first response after opening the screen is taken, never the previous cache.
  if (record === null && query.data && !query.isFetching && (query.fulfilledTimeStamp ?? 0) >= openedAt) {
    setRecord(query.data)
  }

  /**
   * The gateway does not say whether the 409 is because of the version or the unique field: it is deduced by
   * comparing the server's version with the one that was loaded.
   */
  async function explainConflict(loaded: Detail, setError: UseFormSetError<Input>) {
    let current: Detail
    try {
      current = await reload()
    } catch {
      setNotice({ kind: 'error', message: CONFLICT_UNKNOWN })
      return
    }
    const own = explainOwn?.(current)
    if (own) {
      setNotice({ kind: 'custom', content: own })
      return
    }
    if (current.version === loaded.version && uniqueField) {
      setError(uniqueField, { type: 'server', message: duplicateMessage }, { shouldFocus: true })
      return
    }
    setNotice({ kind: 'conflict', onKeepEditing: () => setNotice(null), onLoadCurrent: () => { setNotice(null); setRecord(current) } })
  }

  async function submit(values: Output, setError: UseFormSetError<Input>): Promise<void> {
    if (record === null) return
    setNotice(null)
    try {
      await save(values, record.version)
    } catch (error) {
      const status = isApiError(error) ? error.status : null
      if (isUncertainWrite(error)) {
        setNotice(uncertainNotice ? { kind: 'custom', content: uncertainNotice } : { kind: 'uncertain', detailPath, from })
      } else if (status === 409) await explainConflict(record, setError)
      else if (status === 404) setIsGone(true)
      else {
        const message = status === 403 ? FORBIDDEN : applyServerErrors(error, setError, fields)
        setNotice(message === null ? null : { kind: 'error', message })
      }
      return
    }
    // Replaces the edit's entry: "back" from the record does not return to an already saved form.
    void navigate(detailPath, { replace: true, state: { ...from, ...LEAVE_CONFIRMED, saved: true } })
  }

  return { record, notice, isGone, submit, cancel: () => void navigate(detailPath, { replace: true, state: from }) }
}
