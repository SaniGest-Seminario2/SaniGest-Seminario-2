import { useState } from 'react'
import { useSearchParams } from 'react-router'
import { TABLE_PAGE_SIZE } from '@/constants/pagination'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { useGetMeQuery } from '@/apis/session/sessionApi'
import { MembershipStatusBadge, RoleBadge } from '@/components/common/memberBadges'
import { formatDateTime } from '@/shared/lib/formatDate'
import {
  ROLE_LABELS, type MembershipStatus, type Role,
} from '@/types/membership'
import { Can } from '@/components/company/Can'
import { translator } from '@/shared/i18n'
import { Alert, Button, DataTable, EmptyState, Pagination, Panel, type Column } from '@/components/ui'
import { useGetCompanyQuery, useGetMembersQuery } from '@/apis/team/teamApi'
import { InviteUserDialog } from './InviteUserDialog'
import { SearchFilter } from './SearchFilter'
import { ChangeRoleModal, MemberDetailModal, MemberStatusDialog } from './MemberDialogs'
import { TransferOwnershipDialog } from './TransferOwnershipDialog'
import { getAssignableRoles, getMemberActions, type MemberAction } from '@/services/team/memberPolicy'
import { memberDisplayName, type MemberDisplay } from '@/services/team/memberDisplayName'
import type { MembershipBody } from '@/types/team'
import { useActor } from '@/hooks/team/useActor'
import styles from './team.module.css'

const t = translator('team')
const common = translator('common')
const doc = translator('documents')

const MAX_PAGE = 10_000
/** Same as the backend (`q`, max. 100). */
const SEARCH_MAX = 100
const STATUSES: readonly MembershipStatus[] = ['ACTIVE', 'SUSPENDED', 'INACTIVE']
const ROLES = Object.keys(ROLE_LABELS) as Role[]

const STATUS_FILTER_LABELS: Record<MembershipStatus, string> = { ACTIVE: t('activeMembers'), SUSPENDED: t('suspendedMembers'), INACTIVE: common('membershipInactive') }

type MemberDialog = { kind: MemberAction | 'detail'; member: MembershipBody; display: MemberDisplay }

/** The filters live in the URL (they are not sensitive data): they survive reloading and can be shared. */
function useMemberFilters() {
  const [params, setParams] = useSearchParams()
  const rawStatus = params.get('status')
  const rawRole = params.get('role')
  const rawPage = Number(params.get('page') ?? '0')
  const status = STATUSES.includes(rawStatus as MembershipStatus) ? (rawStatus as MembershipStatus) : undefined
  const role = ROLES.includes(rawRole as Role) ? (rawRole as Role) : undefined
  const page = Number.isInteger(rawPage) && rawPage >= 0 && rawPage <= MAX_PAGE ? rawPage : 0
  const searchText = (params.get('q') ?? '').trim().slice(0, SEARCH_MAX)

  function update(changes: { status?: string; role?: string; q?: string; page?: number }) {
    setParams((current) => {
      const next = new URLSearchParams(current)
      for (const [key, value] of Object.entries(changes)) {
        if (value === undefined || value === '' || (key === 'page' && value === 0)) next.delete(key)
        else next.set(key, String(value))
      }
      // Changing a filter returns to the first page.
      if (!('page' in changes)) next.delete('page')
      return next
    })
  }
  return { status, role, q: searchText, page, update }
}

export function MembersTab() {
  const companyId = useActiveCompanyId() as number
  const { status, role, q: searchText, page, update } = useMemberFilters()
  const { data, error, isFetching, refetch } = useGetMembersQuery({
    companyId, page, size: TABLE_PAGE_SIZE, status, role, ...(searchText ? { q: searchText } : {}),
  })
  const { data: me } = useGetMeQuery()
  const actor = useActor()
  const [dialog, setDialog] = useState<MemberDialog | null>(null)
  const [notice, setNotice] = useState<string | null>(null)
  const [inviting, setInviting] = useState(false)
  // Only for the transfer's confirmation text (the company's name).
  const { data: company } = useGetCompanyQuery(companyId, { skip: dialog?.kind !== 'transferOwnership' })

  const columns: Column<MembershipBody>[] = [
    {
      key: 'member', header: t('user'), render: (member) => {
        // The email has its own column: here only the name.
        const display = memberDisplayName(member, me?.id)
        return <span className={styles.memberName} title={display.title ?? undefined}>{display.name}</span>
      },
    },
    {
      key: 'email', header: common('emailShort'),
      // Null if the user service did not respond: the list is shown anyway.
      render: (member) => member.email ?? <span className={styles.muted}>—</span>,
    },
    { key: 'role', header: common('role'), render: (member) => <RoleBadge role={member.role} /> },
    { key: 'status', header: doc('status'), render: (member) => <MembershipStatusBadge status={member.status} /> },
    { key: 'joinedAt', header: t('joined'), render: (member) => formatDateTime(member.joinedAt) },
  ]

  function openDialog(kind: MemberDialog['kind'], member: MembershipBody) {
    setNotice(null)
    setDialog({ kind, member, display: memberDisplayName(member, me?.id) })
  }

  function finishDialog(message: string) {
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
        <SearchFilter label={t('searchUser')} maxLength={SEARCH_MAX} value={searchText} onChange={(value) => update({ q: value })} />
        <select aria-label={doc('status')} value={status ?? ''} onChange={(event) => update({ status: event.target.value })}>
          <option value="">{t('activeOrSuspended')}</option>
          {STATUSES.map((text) => <option key={text} value={text}>{STATUS_FILTER_LABELS[text]}</option>)}
        </select>
        <select aria-label={common('role')} value={role ?? ''} onChange={(event) => update({ role: event.target.value })}>
          <option value="">{t('allRoles')}</option>
          {ROLES.map((row) => <option key={row} value={row}>{ROLE_LABELS[row]}</option>)}
        </select>
      </div>
      {notice && <Alert variant="success">{notice}</Alert>}
      <DataTable
        bare
        caption={t('companyUsers')}
        columns={columns}
        rows={data?.items}
        rowKey={(member) => member.membershipId}
        loading={isFetching}
        error={error}
        onRetry={() => void refetch()}
        emptyState={<EmptyState title={searchText ? t('noMatch', { query: searchText }) : t('noMembers')} />}
        actions={(member) => <Button variant="secondary" onClick={() => openDialog('detail', member)}>{common('viewDetail')}</Button>}
        footer={data && <Pagination page={data} disabled={isFetching} onPageChange={(next) => update({ page: next })} />}
      />

      {inviting && (
        <InviteUserDialog companyId={companyId} actorRole={actor?.role} onClose={() => setInviting(false)}
          onSent={(email) => { setInviting(false); setNotice(t('inviteSent', { email })) }} />
      )}
      {dialog?.kind === 'detail' && (
        <MemberDetailModal companyId={companyId} member={dialog.member} display={dialog.display}
          actions={actor ? getMemberActions(actor, dialog.member) : []}
          onAction={(action) => openDialog(action, dialog.member)} onClose={() => setDialog(null)} />
      )}
      {dialog?.kind === 'changeRole' && actor && (
        <ChangeRoleModal companyId={companyId} member={dialog.member} display={dialog.display}
          roles={getAssignableRoles(actor.role)} onClose={() => setDialog(null)} onDone={finishDialog} />
      )}
      {(dialog?.kind === 'suspend' || dialog?.kind === 'reactivate' || dialog?.kind === 'remove') && (
        <MemberStatusDialog kind={dialog.kind} companyId={companyId} member={dialog.member} display={dialog.display}
          onClose={() => setDialog(null)} onDone={finishDialog} />
      )}
      {dialog?.kind === 'transferOwnership' && company && (
        <TransferOwnershipDialog open companyId={companyId} companyName={company.name}
          newOwnerUserId={dialog.member.userId} newOwnerLabel={dialog.display.name}
          onClose={() => setDialog(null)} onTransferred={() => finishDialog(t('transferred'))} />
      )}
    </Panel>
  )
}
