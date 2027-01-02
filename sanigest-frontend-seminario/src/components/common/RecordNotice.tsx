import { Actions, Alert, Button, LinkButton } from '@/components/ui'
import type { RecordEditorNotice } from '@/hooks/common/useRecordEditor'
import { translator } from '@/shared/i18n'

const t = translator('common')

/** Why `useRecordEditor` could not save, with what can be done about it. */
export function RecordNotice({ notice }: { notice: RecordEditorNotice }) {
  switch (notice.kind) {
    case 'custom': return notice.content
    case 'error': return <Alert variant="error">{notice.message}</Alert>
    case 'conflict':
      return (
        <Alert variant="error">
          <p>{t('editConflict')}</p>
          <Actions>
            <Button variant="secondary" onClick={notice.onKeepEditing}>{t('keepEditing')}</Button>
            <Button onClick={notice.onLoadCurrent}>{t('loadCurrentVersion')}</Button>
          </Actions>
        </Alert>
      )
    case 'uncertain':
      return (
        <Alert variant="error">
          <p>{t('editUncertain')}</p>
          <LinkButton to={notice.detailPath} state={notice.from}>{t('viewRecord')}</LinkButton>
        </Alert>
      )
  }
}
