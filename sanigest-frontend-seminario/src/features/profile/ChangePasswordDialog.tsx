import { zodResolver } from '@hookform/resolvers/zod'
import { useState } from 'react'
import { useForm } from 'react-hook-form'
import { z } from 'zod'
import { isUncertainWrite } from '@/shared/api'
import { applyServerErrors } from '@/shared/forms/applyServerErrors'
import { useSingleSubmit } from '@/shared/hooks/useSingleSubmit'
import { Actions, Alert, Button, Modal, TextField } from '@/shared/ui'
import { useChangePasswordMutation } from './profileApi'

const UNCERTAIN = 'No pudimos confirmar el cambio. Prueba a iniciar sesión con la nueva contraseña antes de repetirlo.'

/** Mismos límites que la política del realm de Keycloak, que es quien decide. Los espacios cuentan: no se recortan. */
const schema = z.object({
  currentPassword: z.string().min(1, 'Es obligatorio'),
  newPassword: z.string().min(12, 'Debe tener al menos 12 caracteres').max(128, 'Debe tener como máximo 128 caracteres'),
  confirmation: z.string().min(1, 'Es obligatorio'),
}).refine((v) => v.newPassword !== v.currentPassword, {
  path: ['newPassword'], message: 'Debe ser distinta de la actual', when: () => true,
}).refine((v) => v.confirmation === '' || v.confirmation === v.newPassword, {
  path: ['confirmation'], message: 'Las contraseñas no coinciden', when: () => true,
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
    <Modal open title="Cambiar contraseña" onClose={onClose} busy={saving}>
      <form onSubmit={(event) => void handleSubmit(submit)(event)} noValidate style={{ display: 'grid', gap: 16 }}>
        {notice && <Alert variant="error">{notice}</Alert>}
        <input type="text" name="username" autoComplete="username" value={email} readOnly hidden />
        <TextField label="Contraseña actual" type="password" required autoComplete="current-password"
          {...register('currentPassword')} error={errors.currentPassword?.message} />
        <TextField label="Nueva contraseña" type="password" required autoComplete="new-password" hint="Mínimo 12 caracteres."
          {...register('newPassword')} error={errors.newPassword?.message} />
        <TextField label="Confirmar contraseña" type="password" required autoComplete="new-password"
          {...register('confirmation')} error={errors.confirmation?.message} />
        <Actions>
          <Button variant="secondary" onClick={onClose} disabled={saving}>Cancelar</Button>
          <Button type="submit" loading={saving} loadingText="Guardando…">Guardar</Button>
        </Actions>
      </form>
    </Modal>
  )
}
