import { zodResolver } from '@hookform/resolvers/zod'
import { useState } from 'react'
import { useForm } from 'react-hook-form'
import { z } from 'zod'
import { isUncertainWrite } from '@/shared/api'
import { applyServerErrors } from '@/shared/forms/applyServerErrors'
import { useSingleSubmit } from '@/shared/hooks/useSingleSubmit'
import { Actions, Alert, Button, Modal, TextField } from '@/shared/ui'
import { useChangePasswordMutation } from './profileApi'
import { translator } from '@/shared/i18n'

const common = translator('common')
const t = translator('profile')

const UNCERTAIN = t('passwordUncertain')

const MIN_LENGTH = 12
const MAX_LENGTH = 128

/** Mismos límites que la política del realm de Keycloak, que es quien decide. Los espacios cuentan: no se recortan. */
const schema = z.object({
  currentPassword: z.string().min(1, common('required')),
  newPassword: z.string().min(MIN_LENGTH, t('passwordMin', { min: MIN_LENGTH })).max(MAX_LENGTH, common('maxLength', { max: MAX_LENGTH })),
  confirmation: z.string().min(1, common('required')),
}).refine((v) => v.newPassword !== v.currentPassword, {
  path: ['newPassword'], message: t('passwordSame'), when: () => true,
}).refine((v) => v.confirmation === '' || v.confirmation === v.newPassword, {
  path: ['confirmation'], message: t('passwordMismatch'), when: () => true,
})
type Form = z.infer<typeof schema>

type Props = {
  /** Para que el gestor de contraseñas del navegador sepa qué cuenta actualizar. */
  email: string
  onClose: () => void
  onChanged: () => void
}

/** Montar solo mientras está abierto: así las contraseñas no quedan en memoria al cerrarlo. */
export function ChangePasswordDialog({ email, onClose, onChanged }: Props) {
  const [changePassword, { reset: forget }] = useChangePasswordMutation()
  const [notice, setNotice] = useState<string | null>(null)
  const { register, handleSubmit, setError, formState: { errors } } = useForm<Form>({
    resolver: zodResolver(schema), defaultValues: { currentPassword: '', newPassword: '', confirmation: '' },
  })
  const [submit, saving] = useSingleSubmit(async ({ currentPassword, newPassword }: Form) => {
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
