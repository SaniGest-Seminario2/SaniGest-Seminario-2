import { useState, type ReactNode } from 'react'
import type { FieldValues, Path, UseFormSetError } from 'react-hook-form'
import { useNavigate } from 'react-router'
import { isApiError, isUncertainWrite } from '@/shared/api'
import { applyServerErrors } from '@/shared/forms/applyServerErrors'
import { LEAVE_CONFIRMED } from '@/shared/lib/unsavedChanges'
import type { FromList } from '@/shared/lib/recordNavigation'
import { Actions, Alert, Button, LinkButton } from '@/shared/ui'
import { translator } from '@/shared/i18n'

const t = translator('common')

const FORBIDDEN = t('editForbidden')
const DUPLICATE = t('editDuplicate')
const CONFLICT = t('editConflict')
const CONFLICT_UNKNOWN = t('editConflictUnknown')
const UNCERTAIN = t('editUncertain')

type Options<Detail, Input extends FieldValues, Output> = {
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
}: Options<Detail, Input, Output>) {
  const navigate = useNavigate()
  const [openedAt] = useState(() => Date.now())
  const [record, setRecord] = useState<Detail | null>(null)
  const [notice, setNotice] = useState<ReactNode>(null)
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
          <Button variant="secondary" onClick={() => setNotice(null)}>{t('keepEditing')}</Button>
          <Button onClick={() => { setNotice(null); setRecord(current) }}>{t('loadCurrentVersion')}</Button>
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
            <LinkButton to={detailPath} state={from}>{t('viewRecord')}</LinkButton>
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
    // Replaces the edit's entry: "back" from the record does not return to an already saved form.
    void navigate(detailPath, { replace: true, state: { ...from, ...LEAVE_CONFIRMED, saved: true } })
  }

  return { record, notice, isGone, submit, cancel: () => void navigate(detailPath, { replace: true, state: from }) }
}
