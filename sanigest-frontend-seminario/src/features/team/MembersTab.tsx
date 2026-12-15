import { useState } from 'react'
import { useSearchParams } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { useGetMeQuery } from '@/features/session/sessionApi'
import { MembershipStatusBadge, RoleBadge } from '@/shared/components/badges'
import { formatDateTime } from '@/shared/lib/formatDate'
import {
  MEMBERSHIP_STATUS_LABELS, ROLE_LABELS, type MembershipStatus, type Role,
} from '@/shared/types/session'
import { Alert, Button, DataTable, EmptyState, Pagination, SelectField, type Column } from '@/shared/ui'
import { useGetCompanyQuery, useGetMembersQuery } from './api/teamApi'
import { ChangeRoleModal, MemberDetailModal, MemberStatusDialog } from './components/MemberDialogs'
import { TransferOwnershipDialog } from './components/TransferOwnershipDialog'
import { getAssignableRoles, getMemberActions, type MemberAction } from './model/memberPolicy'
import { memberDisplayName, type MemberDisplay } from './model/memberDisplayName'
import type { MembershipBody } from './model/types'
import { useActor } from './model/useActor'
import styles from './team.module.css'

export const PAGE_SIZE = 20
const MAX_PAGE = 10_000
const STATUSES: readonly MembershipStatus[] = ['ACTIVE', 'SUSPENDED', 'INACTIVE']
const ROLES = Object.keys(ROLE_LABELS) as Role[]

const ACTION_LABELS: Record<MemberAction, string> = {
  changeRole: 'Cambiar rol',
  suspend: 'Suspender',
  reactivate: 'Reactivar',
  remove: 'Dar de baja',
  transferOwnership: 'Transferir propiedad',
}

type Dialog = { kind: MemberAction | 'detail'; member: MembershipBody; display: MemberDisplay }

/** Los filtros viven en la URL (no son datos sensibles): sobreviven al recargar y se pueden compartir. */
function useMemberFilters() {
  const [params, setParams] = useSearchParams()
  const rawStatus = params.get('status')
  const rawRole = params.get('role')
  const rawPage = Number(params.get('page') ?? '0')
  const status = STATUSES.includes(rawStatus as MembershipStatus) ? (rawStatus as MembershipStatus) : undefined
  const role = ROLES.includes(rawRole as Role) ? (rawRole as Role) : undefined
  const page = Number.isInteger(rawPage) && rawPage >= 0 && rawPage <= MAX_PAGE ? rawPage : 0

  function update(changes: { status?: string; role?: string; page?: number }) {
    setParams((current) => {
      const next = new URLSearchParams(current)
      for (const [key, value] of Object.entries(changes)) {
        if (value === undefined || value === '' || (key === 'page' && value === 0)) next.delete(key)
        else next.set(key, String(value))
      }
      // Cambiar un filtro vuelve a la primera página.
      if (!('page' in changes)) next.delete('page')
      return next
    })
  }
  return { status, role, page, update }
}

export function MembersTab() {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { status, role, page, update } = useMemberFilters()
  const { data, error, isFetching, refetch } = useGetMembersQuery({ companyId, page, size: PAGE_SIZE, status, role })
  const { data: me } = useGetMeQuery()
  const actor = useActor()
  const [dialog, setDialog] = useState<Dialog | null>(null)
  const [notice, setNotice] = useState<string | null>(null)
  // Solo para el texto de confirmación de la transferencia (el nombre de la empresa).
  const { data: company } = useGetCompanyQuery(companyId, { skip: dialog?.kind !== 'transferOwnership' })

  const columns: Column<MembershipBody>[] = [
    {
      key: 'member', header: 'Miembro', render: (m) => {
        const display = memberDisplayName(m, me?.id)
        return (
          <span className={styles.memberName} title={display.title ?? undefined}>
            {display.name}
            {display.secondary && <small>{display.secondary}</small>}
          </span>
        )
      },
    },
    { key: 'role', header: 'Rol', render: (m) => <RoleBadge role={m.role} /> },
    { key: 'status', header: 'Estado', render: (m) => <MembershipStatusBadge status={m.status} /> },
    { key: 'joinedAt', header: 'Ingreso', render: (m) => formatDateTime(m.joinedAt) },
  ]

  function open(kind: Dialog['kind'], member: MembershipBody) {
    setNotice(null)
    setDialog({ kind, member, display: memberDisplayName(member, me?.id) })
  }

  function done(message: string) {
    setDialog(null)
    setNotice(message)
  }

  return (
    <>
      <div className={styles.filters}>
        <SelectField label="Estado" value={status ?? ''} onChange={(e) => update({ status: e.target.value })}
          options={[{ value: '', label: 'Todos (activos y suspendidos)' },
            ...STATUSES.map((s) => ({ value: s, label: MEMBERSHIP_STATUS_LABELS[s] }))]} />
        <SelectField label="Rol" value={role ?? ''} onChange={(e) => update({ role: e.target.value })}
          options={[{ value: '', label: 'Todos los roles' }, ...ROLES.map((r) => ({ value: r, label: ROLE_LABELS[r] }))]} />
      </div>
      {notice && <Alert variant="success">{notice}</Alert>}
      <DataTable
        caption="Miembros de la empresa"
        columns={columns}
        rows={data?.items}
        rowKey={(m) => m.membershipId}
        loading={isFetching}
        error={error}
        onRetry={() => void refetch()}
        emptyState={<EmptyState title="No hay miembros con estos filtros" />}
        actions={(m) => (
          <span className={styles.rowActions}>
            <Button variant="link" onClick={() => open('detail', m)}>Ver</Button>
            {(actor ? getMemberActions(actor, m) : []).map((action) => (
              <Button key={action} variant="link" onClick={() => open(action, m)}>{ACTION_LABELS[action]}</Button>
            ))}
          </span>
        )}
        footer={data && <Pagination page={data} disabled={isFetching} onPageChange={(next) => update({ page: next })} />}
      />

      {dialog?.kind === 'detail' && (
        <MemberDetailModal companyId={companyId} member={dialog.member} display={dialog.display} onClose={() => setDialog(null)} />
      )}
      {dialog?.kind === 'changeRole' && actor && (
        <ChangeRoleModal companyId={companyId} member={dialog.member} display={dialog.display}
          roles={getAssignableRoles(actor.role)} onClose={() => setDialog(null)} onDone={done} />
      )}
      {(dialog?.kind === 'suspend' || dialog?.kind === 'reactivate' || dialog?.kind === 'remove') && (
        <MemberStatusDialog kind={dialog.kind} companyId={companyId} member={dialog.member} display={dialog.display}
          onClose={() => setDialog(null)} onDone={done} />
      )}
      {dialog?.kind === 'transferOwnership' && company && (
        <TransferOwnershipDialog open companyId={companyId} companyName={company.name}
          newOwnerUserId={dialog.member.userId} newOwnerLabel={dialog.display.name}
          onClose={() => setDialog(null)} onTransferred={() => done('Propiedad transferida')} />
      )}
    </>
  )
}
