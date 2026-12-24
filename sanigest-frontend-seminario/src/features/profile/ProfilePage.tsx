import { zodResolver } from '@hookform/resolvers/zod'
import { useEffect, useState } from 'react'
import { useForm } from 'react-hook-form'
import { z } from 'zod'
import { useAppSelector } from '@/app/hooks'
import {
  clearAccountAction, peekAccountAction, type AccountAction, type AccountActionResult,
} from '@/features/auth/accountAction'
import { startAccountAction } from '@/features/auth/keycloak'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { useRole } from '@/features/company/usePermission'
import { useGetMeQuery, useGetMyCompaniesQuery } from '@/features/session/sessionApi'
import { getErrorMessage } from '@/shared/api'
import { UnsavedChangesDialog } from '@/shared/components/UnsavedChangesDialog'
import { useToast } from '@/shared/components/Toast'
import { applyServerErrors } from '@/shared/forms/applyServerErrors'
import { optionalPhone } from '@/shared/forms/fieldSchemas'
import { useSingleSubmit } from '@/shared/hooks/useSingleSubmit'
import { formatDate } from '@/shared/lib/formatDate'
import { initials } from '@/shared/lib/initials'
import { runAfterUnsavedCheck } from '@/shared/lib/unsavedChanges'
import { ROLE_LABELS, type UserBody } from '@/shared/types/session'
import { Alert, Button, DetailList, PageHeader, Panel, Spinner, StatusBadge, TextField } from '@/shared/ui'
import { ChangePasswordDialog } from './ChangePasswordDialog'
import { useUpdateMeMutation } from './profileApi'
import styles from './ProfilePage.module.css'

const ACTION_DONE: Readonly<Record<AccountAction, string>> = {
  UPDATE_PROFILE: 'Tu nombre se actualizó.',
}

/** Datos del usuario. El teléfono se guarda en SaniGest; el nombre se cambia en Keycloak. */
export function ProfilePage() {
  const { data: me, error, isLoading, refetch } = useGetMeQuery()
  return (
    <>
      <PageHeader title="Mi perfil" />
      <ActionNotice />
      {me ? <Profile me={me} /> : isLoading ? <Spinner label="Cargando perfil…" /> : (
        <Alert variant="error">
          <p>{getErrorMessage(error)}</p>
          <Button variant="link" onClick={() => void refetch()}>Reintentar</Button>
        </Alert>
      )}
    </>
  )
}

/** Resultado de lo que se acaba de hacer en Keycloak; se muestra una sola vez. Cancelar no necesita aviso. */
function ActionNotice() {
  const [result] = useState<AccountActionResult | null>(peekAccountAction)
  useEffect(clearAccountAction, [])
  if (result === null || result.status === 'cancelled') return null
  return result.status === 'success'
    ? <Alert variant="success">{ACTION_DONE[result.action]}</Alert>
    : <Alert variant="error">No se pudo completar el cambio. Intenta nuevamente.</Alert>
}

function Profile({ me }: { me: UserBody }) {
  const companyId = useAppSelector(selectActiveCompanyId)
  const { data: companies } = useGetMyCompaniesQuery()
  const role = useRole()
  const [leaving, setLeaving] = useState(false)
  const [leaveFailed, setLeaveFailed] = useState(false)
  const fullName = `${me.firstName} ${me.lastName}`.trim()

  function openKeycloak(action: AccountAction) {
    runAfterUnsavedCheck(() => {
      setLeaveFailed(false)
      setLeaving(true)
      startAccountAction(action).catch(() => {
        setLeaving(false)
        setLeaveFailed(true)
      })
    })
  }

  return (
    <>
      {leaveFailed && <Alert variant="error">No fue posible conectar con el servicio de autenticación. Intenta nuevamente.</Alert>}
      <Panel className={styles.panel}>
        <div className={styles.head}>
          <div className={styles.avatar} aria-hidden="true">{initials(`${me.firstName.trim()[0] ?? ''} ${me.lastName.trim()[0] ?? ''}`)}</div>
          <div className={styles.identity}>
            <h2>{fullName}</h2>
            <p>{me.email}</p>
          </div>
          <Button variant="secondary" disabled={leaving} onClick={() => openKeycloak('UPDATE_PROFILE')}>Cambiar nombre</Button>
        </div>
        <h3>Información de la cuenta</h3>
        <DetailList items={[
          { label: 'Correo', value: <>{me.email} {me.emailVerified && <StatusBadge>Verificado</StatusBadge>}</> },
          { label: 'Empresa activa', value: companies?.find((c) => c.companyId === companyId)?.companyName },
          { label: 'Rol en la empresa', value: role && ROLE_LABELS[role] },
          { label: 'Miembro desde', value: formatDate(me.createdAt) },
        ]} />
        <p className={styles.note}>Usas tu correo para iniciar sesión, por eso no se puede cambiar.</p>
      </Panel>

      <ContactPanel phone={me.phone ?? ''} />

      <SecurityPanel email={me.email} />
    </>
  )
}

function SecurityPanel({ email }: { email: string }) {
  const [open, setOpen] = useState(false)
  const [toast, showToast] = useToast()
  return (
    <Panel className={styles.panel}>
      <h3>Seguridad</h3>
      <p className={styles.note}>Te pediremos tu contraseña actual para confirmar que eres tú.</p>
      <Button variant="secondary" onClick={() => setOpen(true)}>Cambiar contraseña</Button>
      {open && (
        <ChangePasswordDialog email={email} onClose={() => setOpen(false)} onChanged={() => {
          setOpen(false)
          showToast('Contraseña actualizada')
        }} />
      )}
      {toast}
    </Panel>
  )
}

const contactSchema = z.object({ phone: optionalPhone })
type ContactForm = z.infer<typeof contactSchema>

function ContactPanel({ phone }: { phone: string }) {
  const [updateMe] = useUpdateMeMutation()
  const [notice, setNotice] = useState<string | null>(null)
  const [toast, showToast] = useToast()
  const { register, handleSubmit, reset, setError, formState: { errors, isDirty } } = useForm<ContactForm>({
    resolver: zodResolver(contactSchema), defaultValues: { phone },
  })
  const [submit, saving] = useSingleSubmit(async (values: ContactForm) => {
    setNotice(null)
    try {
      const saved = await updateMe({ phone: values.phone || null }).unwrap()
      reset({ phone: saved.phone ?? '' })
      showToast('Teléfono actualizado')
    } catch (error) {
      setNotice(applyServerErrors(error, setError, ['phone']))
    }
  })

  return (
    <Panel className={styles.panel}>
      <h3>Contacto</h3>
      {notice && <Alert variant="error">{notice}</Alert>}
      <form className={styles.form} onSubmit={(event) => void handleSubmit(submit)(event)} noValidate>
        <TextField label="Teléfono" type="tel" autoComplete="tel" placeholder="809-555-1234" hint="Opcional. Déjalo vacío para quitarlo."
          {...register('phone')} error={errors.phone?.message} />
        <Button type="submit" loading={saving} loadingText="Guardando…" disabled={!isDirty}>Guardar cambios</Button>
      </form>
      <UnsavedChangesDialog when={isDirty} />
      {toast}
    </Panel>
  )
}
