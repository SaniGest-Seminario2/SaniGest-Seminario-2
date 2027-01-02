import { useState } from 'react'
import { useAppDispatch } from '@/hooks/common/useAppDispatch'
import { MembershipStatusBadge, RoleBadge } from '@/components/common/memberBadges'
import { formatDateTime } from '@/shared/lib/formatDate'
import { ROLE_LABELS, type Role } from '@/types/membership'
import { Actions, Alert, Button, ConfirmDialog, DetailList, Modal, SelectField, Spinner } from '@/components/ui'
import {
  teamApi, useChangeMemberRoleMutation, useGetMemberQuery, useReactivateMemberMutation, useRemoveMemberMutation,
  useSuspendMemberMutation,
} from '@/apis/team/teamApi'
import type { MemberDisplay } from '@/services/team/memberDisplayName'
import { memberActionError } from '@/errors/teamErrors'
import type { MemberAction } from '@/services/team/memberPolicy'
import type { MembershipBody } from '@/types/team'
import { getErrorMessage } from '@/errors/apiError'
import { translator } from '@/shared/i18n'

const t = translator('team')
const common = translator('common')
const doc = translator('documents')

type BaseProps = {
  companyId: number
  member: MembershipBody
  display: MemberDisplay
  onClose: () => void
}

/** After a 404/409/504 the list became outdated: it is requested again (without repeating the action). */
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

/** Texts of the actions in the detail (the mockup's: removal is called "Retirar acceso"). */
const MEMBER_ACTION_LABELS: Record<MemberAction, string> = {
  changeRole: t('changeRole'),
  suspend: t('suspend'),
  reactivate: t('reactivate'),
  remove: t('removeAccess'),
  transferOwnership: t('transferOwnership'),
}

/** `<dialog id="detalle">` of the mockup: the member's data and, below, their actions according to the policy. */
export function MemberDetailModal({ companyId, member, display, actions, onAction, onClose }: BaseProps & {
  actions: readonly MemberAction[]
  onAction: (action: MemberAction) => void
}) {
  const { data, error, isFetching, refetch } = useGetMemberQuery({ companyId, userId: member.userId })
  const current = data ?? member
  return (
    <Modal open title={display.name} onClose={onClose}
      footer={(
        <Actions>
          {actions.map((action) => (
            <Button key={action} variant="secondary" onClick={() => onAction(action)}>{MEMBER_ACTION_LABELS[action]}</Button>
          ))}
          <Button variant="secondary" onClick={onClose}>{common('close')}</Button>
        </Actions>
      )}>
      {error ? (
        <Alert variant="error">
          <p>{getErrorMessage(error, { 404: t('notMember') })}</p>
          <Button variant="link" onClick={() => void refetch()}>{common('retry')}</Button>
        </Alert>
      ) : isFetching && !data ? <Spinner /> : (
        <DetailList items={[
          { label: common('emailShort'), value: current.email },
          { label: common('role'), value: <RoleBadge role={current.role} /> },
          { label: doc('status'), value: <MembershipStatusBadge status={current.status} /> },
          { label: t('joined'), value: formatDateTime(current.joinedAt) },
          { label: t('lastUpdate'), value: formatDateTime(current.updatedAt) },
        ]} />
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
      onDone(t('roleUpdated'))
    } catch (caught) {
      fail(caught)
    }
  }

  return (
    <Modal open title={t('changeRole')} onClose={onClose} busy={isLoading}>
      <form onSubmit={(event) => { event.preventDefault(); void submit() }} style={{ display: 'grid', gap: 16 }}>
        {error && <Alert variant="error">{error}</Alert>}
        <p style={{ margin: 0 }}>{t('currentRole', { name: display.name, role: ROLE_LABELS[member.role] })}</p>
        <SelectField label={t('newRole')} required value={role} onChange={(event) => setRole(event.target.value as Role)}
          options={options.map((value) => ({ value, label: ROLE_LABELS[value] }))} disabled={isLoading} />
        <Actions>
          <Button variant="secondary" onClick={onClose} disabled={isLoading}>{common('cancel')}</Button>
          <Button type="submit" loading={isLoading} disabled={!role}>{common('save')}</Button>
        </Actions>
      </form>
    </Modal>
  )
}

type StatusKind = 'suspend' | 'reactivate' | 'remove'

const STATUS_COPY: Record<StatusKind, { title: string; confirm: string; done: string; danger: boolean; text: (name: string) => string }> = {
  suspend: {
    title: t('suspendMember'), confirm: t('suspend'), done: t('memberSuspended'), danger: false,
    text: (name) => t('suspendText', { name }),
  },
  reactivate: {
    title: t('reactivateMember'), confirm: t('reactivate'), done: t('memberReactivated'), danger: false,
    text: (name) => t('reactivateText', { name }),
  },
  remove: {
    title: t('removeAccess'), confirm: t('removeAccess'), done: t('accessRemoved'), danger: true,
    text: (name) => t('removeText', { name }),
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
