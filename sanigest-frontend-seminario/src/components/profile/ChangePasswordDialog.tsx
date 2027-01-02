import { zodResolver } from '@hookform/resolvers/zod'
import { useState } from 'react'
import { useForm } from 'react-hook-form'
import { z } from 'zod'
import { isUncertainWrite } from '@/errors/apiError'
import { applyServerErrors } from '@/errors/applyServerErrors'
import { useSingleSubmit } from '@/hooks/common/useSingleSubmit'
import { Actions, Alert, Button, Modal, TextField } from '@/components/ui'
import { useChangePasswordMutation } from '@/apis/profile/profileApi'
import { translator } from '@/shared/i18n'

const common = translator('common')
const t = translator('profile')

const UNCERTAIN = t('passwordUncertain')

const MIN_LENGTH = 12
const MAX_LENGTH = 128

/** Same limits as the policy of Keycloak's realm, which is the one that decides. Spaces count: they are not trimmed. */
const schema = z.object({
  currentPassword: z.string().min(1, common('required')),
  newPassword: z.string().min(MIN_LENGTH, t('passwordMin', { min: MIN_LENGTH })).max(MAX_LENGTH, common('maxLength', { max: MAX_LENGTH })),
  confirmation: z.string().min(1, common('required')),
}).refine((values) => values.newPassword !== values.currentPassword, {
  path: ['newPassword'], message: t('passwordSame'), when: () => true,
}).refine((values) => values.confirmation === '' || values.confirmation === values.newPassword, {
  path: ['confirmation'], message: t('passwordMismatch'), when: () => true,
})
type ChangePasswordForm = z.infer<typeof schema>

type Props = {
  /** So that the browser's password manager knows which account to update. */
  email: string
  onClose: () => void
  onChanged: () => void
}

/** Mount only while it is open: that way the passwords do not stay in memory when it is closed. */
export function ChangePasswordDialog({ email, onClose, onChanged }: Props) {
  const [changePassword, { reset: forget }] = useChangePasswordMutation()
  const [notice, setNotice] = useState<string | null>(null)
  const { register, handleSubmit, setError, formState: { errors } } = useForm<ChangePasswordForm>({
    resolver: zodResolver(schema), defaultValues: { currentPassword: '', newPassword: '', confirmation: '' },
  })
  const [submit, saving] = useSingleSubmit(async ({ currentPassword, newPassword }: ChangePasswordForm) => {
    setNotice(null)
    try {
      await changePassword({ currentPassword, newPassword }).unwrap()
      onChanged()
    } catch (error) {
      setNotice(isUncertainWrite(error) ? UNCERTAIN : applyServerErrors(error, setError, ['currentPassword', 'newPassword']))
    } finally {
      forget()
    }
  })

  return (
    <Modal open title={t('changePassword')} onClose={onClose} busy={saving}>
      <form onSubmit={(event) => void handleSubmit(submit)(event)} noValidate style={{ display: 'grid', gap: 16 }}>
        {notice && <Alert variant="error">{notice}</Alert>}
        <input type="text" name="username" autoComplete="username" value={email} readOnly hidden />
        <TextField label={t('currentPassword')} type="password" required autoComplete="current-password"
          {...register('currentPassword')} error={errors.currentPassword?.message} />
        <TextField label={t('newPassword')} type="password" required autoComplete="new-password" hint={t('newPasswordHint', { min: MIN_LENGTH })}
          {...register('newPassword')} error={errors.newPassword?.message} />
        <TextField label={t('confirmPassword')} type="password" required autoComplete="new-password"
          {...register('confirmation')} error={errors.confirmation?.message} />
        <Actions>
          <Button variant="secondary" onClick={onClose} disabled={saving}>{common('cancel')}</Button>
          <Button type="submit" loading={saving} loadingText={common('saving')}>{common('save')}</Button>
        </Actions>
      </form>
    </Modal>
  )
}
