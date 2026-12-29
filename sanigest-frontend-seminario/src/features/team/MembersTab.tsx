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
import { translator } from '@/shared/i18n'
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

const t = translator('team')
const common = translator('common')
const doc = translator('documents')

export const PAGE_SIZE = 20
const MAX_PAGE = 10_000
/** Igual que el backend (`q`, máx. 100). */
const SEARCH_MAX = 100
const STATUSES: readonly MembershipStatus[] = ['ACTIVE', 'SUSPENDED', 'INACTIVE']
const ROLES = Object.keys(ROLE_LABELS) as Role[]

const STATUS_FILTER_LABELS: Record<MembershipStatus, string> = { ACTIVE: t('activeMembers'), SUSPENDED: t('suspendedMembers'), INACTIVE: common('membershipInactive') }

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
      key: 'member', header: t('user'), render: (m) => {
        // El correo tiene su propia columna: aquí solo el nombre.
        const display = memberDisplayName(m, me?.id)
        return <span className={styles.memberName} title={display.title ?? undefined}>{display.name}</span>
      },
    },
    {
      key: 'email', header: common('emailShort'),
      // Nulo si el servicio de usuarios no respondió: el listado se muestra igual.
      render: (m) => m.email ?? <span className={styles.muted}>—</span>,
    },
    { key: 'role', header: common('role'), render: (m) => <RoleBadge role={m.role} /> },
    { key: 'status', header: doc('status'), render: (m) => <MembershipStatusBadge status={m.status} /> },
    { key: 'joinedAt', header: t('joined'), render: (m) => formatDateTime(m.joinedAt) },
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
        <h2>{t('companyUsers')}</h2>
        <Can permission="MEMBERS_INVITE">
          <Button onClick={() => { setNotice(null); setInviting(true) }}>{t('newInvite')}</Button>
        </Can>
      </div>
      <div className={styles.filters}>
        <SearchFilter label={t('searchUser')} maxLength={SEARCH_MAX} value={q} onChange={(value) => update({ q: value })} />
        <select aria-label={doc('status')} value={status ?? ''} onChange={(e) => update({ status: e.target.value })}>
          <option value="">{t('activeOrSuspended')}</option>
          {STATUSES.map((s) => <option key={s} value={s}>{STATUS_FILTER_LABELS[s]}</option>)}
        </select>
        <select aria-label={common('role')} value={role ?? ''} onChange={(e) => update({ role: e.target.value })}>
          <option value="">{t('allRoles')}</option>
          {ROLES.map((r) => <option key={r} value={r}>{ROLE_LABELS[r]}</option>)}
        </select>
      </div>
      {notice && <Alert variant="success">{notice}</Alert>}
      <DataTable
        bare
        caption={t('companyUsers')}
        columns={columns}
        rows={data?.items}
        rowKey={(m) => m.membershipId}
        loading={isFetching}
        error={error}
        onRetry={() => void refetch()}
        emptyState={<EmptyState title={q ? t('noMatch', { query: q }) : t('noMembers')} />}
        actions={(m) => <Button variant="secondary" onClick={() => open('detail', m)}>{common('viewDetail')}</Button>}
        footer={data && <Pagination page={data} disabled={isFetching} onPageChange={(next) => update({ page: next })} />}
      />

      {inviting && (
        <InviteUserDialog companyId={companyId} actorRole={actor?.role} onClose={() => setInviting(false)}
          onSent={(email) => { setInviting(false); setNotice(t('inviteSent', { email })) }} />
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
          onClose={() => setDialog(null)} onTransferred={() => done(t('transferred'))} />
      )}
    </Panel>
  )
}
