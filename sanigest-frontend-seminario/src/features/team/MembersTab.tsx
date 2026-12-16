import { useState } from 'react'
import { useSearchParams } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { useGetMeQuery } from '@/features/session/sessionApi'
import { MembershipStatusBadge, RoleBadge } from '@/shared/components/badges'
import { formatDateTime } from '@/shared/lib/formatDate'
import {
  ROLE_LABELS, type MembershipStatus, type Role,
} from '@/shared/types/session'
import { Can } from '@/features/company/Can'
import { Alert, Button, DataTable, EmptyState, Pagination, Panel, type Column } from '@/shared/ui'
import { useGetCompanyQuery, useGetMembersQuery } from './api/teamApi'
import { InviteUserDialog } from './components/InviteUserDialog'
import { SearchFilter } from './components/SearchFilter'
import { ChangeRoleModal, MemberDetailModal, MemberStatusDialog } from './components/MemberDialogs'
import { TransferOwnershipDialog } from './components/TransferOwnershipDialog'
import { getAssignableRoles, getMemberActions, type MemberAction } from './model/memberPolicy'
import { memberDisplayName, type MemberDisplay } from './model/memberDisplayName'
import type { MembershipBody } from './model/types'
import { useActor } from './model/useActor'
import styles from './team.module.css'

export const PAGE_SIZE = 20
const MAX_PAGE = 10_000
/** Igual que el backend (`q`, máx. 100). */
const SEARCH_MAX = 100
const STATUSES: readonly MembershipStatus[] = ['ACTIVE', 'SUSPENDED', 'INACTIVE']
const ROLES = Object.keys(ROLE_LABELS) as Role[]

const STATUS_FILTER_LABELS: Record<MembershipStatus, string> = { ACTIVE: 'Activos', SUSPENDED: 'Suspendidos', INACTIVE: 'De baja' }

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
  const q = (params.get('q') ?? '').trim().slice(0, SEARCH_MAX)

  function update(changes: { status?: string; role?: string; q?: string; page?: number }) {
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
  return { status, role, q, page, update }
}

export function MembersTab() {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { status, role, q, page, update } = useMemberFilters()
  const { data, error, isFetching, refetch } = useGetMembersQuery({
    companyId, page, size: PAGE_SIZE, status, role, ...(q ? { q } : {}),
  })
  const { data: me } = useGetMeQuery()
  const actor = useActor()
  const [dialog, setDialog] = useState<Dialog | null>(null)
  const [notice, setNotice] = useState<string | null>(null)
  const [inviting, setInviting] = useState(false)
  // Solo para el texto de confirmación de la transferencia (el nombre de la empresa).
  const { data: company } = useGetCompanyQuery(companyId, { skip: dialog?.kind !== 'transferOwnership' })

  const columns: Column<MembershipBody>[] = [
    {
      key: 'member', header: 'Usuario', render: (m) => {
        // El correo tiene su propia columna: aquí solo el nombre.
        const display = memberDisplayName(m, me?.id)
        return <span className={styles.memberName} title={display.title ?? undefined}>{display.name}</span>
      },
    },
    {
      key: 'email', header: 'Correo',
      // Nulo si el servicio de usuarios no respondió: el listado se muestra igual.
      render: (m) => m.email ?? <span className={styles.muted}>—</span>,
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
    <Panel className={styles.panel}>
      <div className={styles.panelTitle}>
        <h2>Usuarios de la empresa</h2>
        <Can permission="MEMBERS_INVITE">
          <Button onClick={() => { setNotice(null); setInviting(true) }}>+ Invitar usuario</Button>
        </Can>
      </div>
      <div className={styles.filters}>
        <SearchFilter label="Buscar usuario" maxLength={SEARCH_MAX} value={q} onChange={(value) => update({ q: value })} />
        <select aria-label="Estado" value={status ?? ''} onChange={(e) => update({ status: e.target.value })}>
          <option value="">Activos y suspendidos</option>
          {STATUSES.map((s) => <option key={s} value={s}>{STATUS_FILTER_LABELS[s]}</option>)}
        </select>
        <select aria-label="Rol" value={role ?? ''} onChange={(e) => update({ role: e.target.value })}>
          <option value="">Todos los roles</option>
          {ROLES.map((r) => <option key={r} value={r}>{ROLE_LABELS[r]}</option>)}
        </select>
      </div>
      {notice && <Alert variant="success">{notice}</Alert>}
      <DataTable
        bare
        caption="Usuarios de la empresa"
        columns={columns}
        rows={data?.items}
        rowKey={(m) => m.membershipId}
        loading={isFetching}
        error={error}
        onRetry={() => void refetch()}
        emptyState={<EmptyState title={q ? `Ningún miembro coincide con «${q}»` : 'No hay miembros con estos filtros'} />}
        actions={(m) => <Button variant="secondary" onClick={() => open('detail', m)}>Ver detalle</Button>}
        footer={data && <Pagination page={data} disabled={isFetching} onPageChange={(next) => update({ page: next })} />}
      />

      {inviting && (
        <InviteUserDialog companyId={companyId} actorRole={actor?.role} onClose={() => setInviting(false)}
          onSent={(email) => { setInviting(false); setNotice(`Invitación enviada a ${email}. Vence en 48 horas.`) }} />
      )}
      {dialog?.kind === 'detail' && (
        <MemberDetailModal companyId={companyId} member={dialog.member} display={dialog.display}
          actions={actor ? getMemberActions(actor, dialog.member) : []}
          onAction={(action) => open(action, dialog.member)} onClose={() => setDialog(null)} />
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
    </Panel>
  )
}
