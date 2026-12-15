import { useState } from 'react'
import { useAppDispatch } from '@/app/hooks'
import { MembershipStatusBadge, RoleBadge } from '@/shared/components/badges'
import { formatDateTime } from '@/shared/lib/formatDate'
import { ROLE_LABELS, type Role } from '@/shared/types/session'
import { Actions, Alert, Button, ConfirmDialog, Modal, SelectField, Spinner } from '@/shared/ui'
import {
  teamApi, useChangeMemberRoleMutation, useGetMemberQuery, useReactivateMemberMutation, useRemoveMemberMutation,
  useSuspendMemberMutation,
} from '../api/teamApi'
import type { MemberDisplay } from '../model/memberDisplayName'
import { memberActionError } from '../model/teamErrors'
import type { MembershipBody } from '../model/types'
import { getErrorMessage } from '@/shared/api'

type BaseProps = {
  companyId: number
  member: MembershipBody
  display: MemberDisplay
  onClose: () => void
}

/** Tras un 404/409/504 la lista quedó desactualizada: se vuelve a pedir (sin repetir la acción). */
function useActionError() {
  const dispatch = useAppDispatch()
  const [error, setError] = useState<string | null>(null)
  return {
    error,
    clear: () => setError(null),
    fail: (caught: unknown) => {
      const mapped = memberActionError(caught)
      setError(mapped.message)
      if (mapped.refresh) dispatch(teamApi.util.invalidateTags(['Member']))
    },
  }
}

export function MemberDetailModal({ companyId, member, display, onClose }: BaseProps) {
  const { data, error, isFetching, refetch } = useGetMemberQuery({ companyId, userId: member.userId })
  const current = data ?? member
  return (
    <Modal open title="Detalle del miembro" onClose={onClose}
      footer={<Actions><Button variant="secondary" onClick={onClose}>Cerrar</Button></Actions>}>
      {error ? (
        <Alert variant="error">
          <p>{getErrorMessage(error, { 404: 'Este miembro ya no pertenece a la empresa.' })}</p>
          <Button variant="link" onClick={() => void refetch()}>Reintentar</Button>
        </Alert>
      ) : isFetching && !data ? <Spinner /> : (
        <dl className="member-details" style={{ display: 'grid', gridTemplateColumns: 'max-content 1fr', gap: '8px 16px', margin: 0 }}>
          <dt>Miembro</dt><dd style={{ margin: 0 }}>{display.name}{display.secondary && <><br />{display.secondary}</>}</dd>
          <dt>ID de usuario</dt><dd style={{ margin: 0, overflowWrap: 'anywhere' }}>{current.userId}</dd>
          <dt>Rol</dt><dd style={{ margin: 0 }}><RoleBadge role={current.role} /></dd>
          <dt>Estado</dt><dd style={{ margin: 0 }}><MembershipStatusBadge status={current.status} /></dd>
          <dt>Ingreso</dt><dd style={{ margin: 0 }}>{formatDateTime(current.joinedAt)}</dd>
          <dt>Última actualización</dt><dd style={{ margin: 0 }}>{formatDateTime(current.updatedAt)}</dd>
        </dl>
      )}
    </Modal>
  )
}

export function ChangeRoleModal({ companyId, member, display, onClose, roles, onDone }: BaseProps & {
  roles: readonly Role[]
  onDone: (message: string) => void
}) {
  const options = roles.filter((role) => role !== member.role)
  const [role, setRole] = useState<Role | ''>(options[0] ?? '')
  const [changeRole, { isLoading }] = useChangeMemberRoleMutation()
  const { error, clear, fail } = useActionError()

  async function submit() {
    if (!role) return
    clear()
    try {
      await changeRole({ companyId, userId: member.userId, role }).unwrap()
      onDone('Rol actualizado')
    } catch (caught) {
      fail(caught)
    }
  }

  return (
    <Modal open title="Cambiar rol" onClose={onClose} busy={isLoading}>
      <form onSubmit={(event) => { event.preventDefault(); void submit() }} style={{ display: 'grid', gap: 16 }}>
        {error && <Alert variant="error">{error}</Alert>}
        <p style={{ margin: 0 }}>{display.name} · rol actual: {ROLE_LABELS[member.role]}</p>
        <SelectField label="Nuevo rol" value={role} onChange={(event) => setRole(event.target.value as Role)}
          options={options.map((value) => ({ value, label: ROLE_LABELS[value] }))} disabled={isLoading} />
        <Actions>
          <Button variant="secondary" onClick={onClose} disabled={isLoading}>Cancelar</Button>
          <Button type="submit" loading={isLoading} disabled={!role}>Guardar</Button>
        </Actions>
      </form>
    </Modal>
  )
}

type StatusKind = 'suspend' | 'reactivate' | 'remove'

const STATUS_COPY: Record<StatusKind, { title: string; confirm: string; done: string; danger: boolean; text: (name: string) => string }> = {
  suspend: {
    title: 'Suspender miembro', confirm: 'Suspender', done: 'Miembro suspendido', danger: false,
    text: (name) => `${name} no podrá acceder a la empresa hasta que lo reactives.`,
  },
  reactivate: {
    title: 'Reactivar miembro', confirm: 'Reactivar', done: 'Miembro reactivado', danger: false,
    text: (name) => `${name} volverá a tener acceso a la empresa con su rol actual.`,
  },
  remove: {
    title: 'Dar de baja', confirm: 'Dar de baja', done: 'Miembro dado de baja', danger: true,
    text: (name) => `${name} perderá el acceso a la empresa. Para que vuelva, tendrás que invitarlo de nuevo.`,
  },
}

export function MemberStatusDialog({ kind, companyId, member, display, onClose, onDone }: BaseProps & {
  kind: StatusKind
  onDone: (message: string) => void
}) {
  const [suspend, suspendState] = useSuspendMemberMutation()
  const [reactivate, reactivateState] = useReactivateMemberMutation()
  const [remove, removeState] = useRemoveMemberMutation()
  const { error, clear, fail } = useActionError()
  const copy = STATUS_COPY[kind]
  const loading = suspendState.isLoading || reactivateState.isLoading || removeState.isLoading

  async function confirm() {
    clear()
    const ref = { companyId, userId: member.userId }
    try {
      if (kind === 'suspend') await suspend(ref).unwrap()
      else if (kind === 'reactivate') await reactivate(ref).unwrap()
      else await remove(ref).unwrap()
      onDone(copy.done)
    } catch (caught) {
      fail(caught)
    }
  }

  return (
    <ConfirmDialog open title={copy.title} description={<p>{copy.text(display.name)}</p>} confirmLabel={copy.confirm}
      danger={copy.danger} loading={loading} error={error} onConfirm={() => void confirm()} onCancel={onClose} />
  )
}
