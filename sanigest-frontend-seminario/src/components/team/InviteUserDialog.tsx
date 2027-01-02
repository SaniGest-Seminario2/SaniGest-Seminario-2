import { zodResolver } from '@hookform/resolvers/zod'
import { useRef, useState } from 'react'
import { useForm } from 'react-hook-form'
import { z } from 'zod'
import { useAppDispatch } from '@/hooks/common/useAppDispatch'
import { baseApi } from '@/apis/client'
import { isApiError, isUncertainWrite } from '@/errors/apiError'
import { applyServerErrors } from '@/errors/applyServerErrors'
import { EMAIL_MAX, EMAIL_MESSAGE, maxLengthMessage, REQUIRED } from '@/shared/forms/fieldSchemas'
import { translator } from '@/shared/i18n'
import { ROLE_LABELS, type Role } from '@/types/membership'
import { Actions, Alert, Button, Modal, SelectField, TextField } from '@/components/ui'
import { useCreateInvitationMutation } from '@/apis/team/teamApi'
import { getAssignableRoles } from '@/services/team/memberPolicy'

const t = translator('team')
const common = translator('common')

const FIELDS = ['email', 'role'] as const
const FORBIDDEN = t('inviteForbidden')
const CONFLICT = t('inviteConflict')
const UNCERTAIN = t('inviteUncertain')

const schema = z.object({
  email: z.string().trim().min(1, REQUIRED).max(EMAIL_MAX, maxLengthMessage(EMAIL_MAX)).pipe(z.email(EMAIL_MESSAGE)),
  role: z.string().min(1, REQUIRED),
})
type InviteUserForm = z.infer<typeof schema>

type Props = {
  companyId: number
  actorRole: Role | null | undefined
  /** Prefilled (e.g. when replacing an invitation that ran out of resends). */
  defaultValues?: { email?: string; role?: Role }
  onClose: () => void
  onSent: (email: string) => void
}

/**
 * `<dialog id="invitar">` of the mockup. The roles come from `getAssignableRoles` (never OWNER; an ADMIN cannot assign
 * ADMIN either).
 * The submission is never retried: after a 504 the invitation may have been created and repeating it would give 409.
 */
export function InviteUserDialog({ companyId, actorRole, defaultValues, onClose, onSent }: Props) {
  const roles = getAssignableRoles(actorRole)
  const dispatch = useAppDispatch()
  const [invite, { isLoading }] = useCreateInvitationMutation()
  const [formError, setFormError] = useState<string | null>(null)
  const submitting = useRef(false)
  const { register, handleSubmit, setError, formState: { errors } } = useForm<InviteUserForm>({
    resolver: zodResolver(schema),
    defaultValues: {
      email: defaultValues?.email ?? '',
      role: defaultValues?.role && roles.includes(defaultValues.role) ? defaultValues.role : roles[0] ?? '',
    },
  })

  async function submit(values: InviteUserForm) {
    if (submitting.current) return
    submitting.current = true
    setFormError(null)
    try {
      await invite({ companyId, email: values.email, role: values.role as Role }).unwrap()
      onSent(values.email)
    } catch (error) {
      if (isUncertainWrite(error)) {
        setFormError(UNCERTAIN)
        dispatch(baseApi.util.invalidateTags(['Invitation']))
      } else if (isApiError(error) && error.status === 403) setFormError(FORBIDDEN)
      else if (isApiError(error) && error.status === 409) setFormError(CONFLICT)
      else setFormError(applyServerErrors(error, setError, FIELDS))
    } finally {
      submitting.current = false
    }
  }

  return (
    <Modal open title={t('inviteUser')} onClose={onClose} busy={isLoading}>
      <form onSubmit={(event) => void handleSubmit(submit)(event)} noValidate style={{ display: 'grid', gap: 16 }}>
        {formError && <Alert variant="error">{formError}</Alert>}
        <TextField label={common('email')} placeholder={t('emailExample')} type="email" required autoComplete="off" {...register('email')}
          error={errors.email?.message} />
        <SelectField label={t('assignedRole')} required options={roles.map((role) => ({ value: role, label: ROLE_LABELS[role] }))}
          {...register('role')} error={errors.role?.message} />
        <Actions>
          <Button variant="secondary" onClick={onClose} disabled={isLoading}>{common('cancel')}</Button>
          <Button type="submit" loading={isLoading}>{t('sendInvitation')}</Button>
        </Actions>
      </form>
    </Modal>
  )
}
