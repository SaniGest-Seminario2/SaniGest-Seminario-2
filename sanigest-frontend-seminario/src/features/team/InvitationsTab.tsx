import { useState } from 'react'
import { useSearchParams } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { Can } from '@/features/company/Can'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { usePermission } from '@/features/company/usePermission'
import { useNow } from '@/shared/hooks/useNow'
import { formatDateTime } from '@/shared/lib/formatDate'
import { ROLE_LABELS, type Role } from '@/shared/types/session'
import { getErrorMessage } from '@/shared/api'
import { translator } from '@/shared/i18n'
import { Alert, Button, Pagination, Panel } from '@/shared/ui'
import { useGetInvitationsQuery } from './api/invitationsApi'
import { InvitationActionButtons } from './components/InvitationActionButtons'
import { InvitationDetailModal, ResendInvitationDialog, RevokeInvitationDialog, type Notice } from './components/InvitationDialogs'
import { InvitationStatusBadge } from './components/InvitationStatusBadge'
import { InviteUserDialog } from './components/InviteUserDialog'
import { SearchFilter } from './components/SearchFilter'
import { getInvitationActions } from './model/invitationPolicy'
import type { InvitationDetailBody, InvitationSort, InvitationStatus } from './model/types'
import { useActor } from './model/useActor'
import styles from './team.module.css'

const t = translator('team')
const common = translator('common')
const doc = translator('documents')

export const INVITATIONS_PAGE_SIZE = 20
const MAX_PAGE = 10_000
const EMAIL_MAX = 254
const SKELETON_CARDS = 3

/** "ALL" in the URL = all (without a filter); without the parameter = pending. */
const STATUS_OPTIONS: readonly { value: InvitationStatus | 'ALL'; label: string }[] = [
  { value: 'PENDING', label: t('pendingOnes') },
  { value: 'ACCEPTED', label: t('acceptedOnes') },
  { value: 'EXPIRED', label: t('expiredOnes') },
  { value: 'REVOKED', label: t('revokedOnes') },
  { value: 'DECLINED', label: t('declinedOnes') },
  { value: 'ALL', label: t('everyOne') },
]
const SORT_OPTIONS: readonly { value: InvitationSort; label: string }[] = [
  { value: 'createdAt,desc', label: t('newest') },
  { value: 'createdAt,asc', label: t('oldest') },
  { value: 'expiresAt,asc', label: t('expireSooner') },
  { value: 'expiresAt,desc', label: t('expireLater') },
]
const ROLES = Object.keys(ROLE_LABELS) as Role[]

type Dialog =
  | { kind: 'detail' | 'resend' | 'revoke'; invitation: InvitationDetailBody }
  | { kind: 'invite'; defaults?: { email: string; role: Role } }

/** Filters in the URL (as in Usuarios): they survive reloading and can be shared. */
function useInvitationFilters() {
  const [params, setParams] = useSearchParams()
  const rawStatus = params.get('status')
  const rawRole = params.get('role')
  const rawSort = params.get('sort')
  const rawPage = Number(params.get('page') ?? '0')
  const statusParam = STATUS_OPTIONS.some((o) => o.value === rawStatus) ? (rawStatus as InvitationStatus | 'ALL') : 'PENDING'
  const role = ROLES.includes(rawRole as Role) ? (rawRole as Role) : undefined
  const sort = SORT_OPTIONS.some((o) => o.value === rawSort) ? (rawSort as InvitationSort) : 'createdAt,desc'
  const email = (params.get('email') ?? '').trim().slice(0, EMAIL_MAX)
  const page = Number.isInteger(rawPage) && rawPage >= 0 && rawPage <= MAX_PAGE ? rawPage : 0

  function update(changes: { status?: string; role?: string; sort?: string; email?: string; page?: number }) {
    setParams((current) => {
      const next = new URLSearchParams(current)
      for (const [key, value] of Object.entries(changes)) {
        const isDefault = value === undefined || value === '' || (key === 'page' && value === 0)
          || (key === 'status' && value === 'PENDING') || (key === 'sort' && value === 'createdAt,desc')
        if (isDefault) next.delete(key)
        else next.set(key, String(value))
      }
      // Changing a filter returns to the first page.
      if (!('page' in changes)) next.delete('page')
      return next
    })
  }
  return { statusParam, status: statusParam === 'ALL' ? undefined : statusParam, role, sort, email, page, update }
}

function outcomeText(invitation: InvitationDetailBody): string {
  switch (invitation.status) {
    case 'PENDING': return t('expiresOn', { date: formatDateTime(invitation.expiresAt) })
    case 'ACCEPTED': return t('acceptedOn', { date: formatDateTime(invitation.acceptedAt) })
    case 'REVOKED': return t('revokedOn', { date: formatDateTime(invitation.revokedAt) })
    case 'DECLINED': return t('declinedOn', { date: formatDateTime(invitation.declinedAt) })
    case 'EXPIRED': return t('expiredOn', { date: formatDateTime(invitation.expiresAt) })
  }
}

export function InvitationsTab() {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const filters = useInvitationFilters()
  const { status, role, sort, email, page, update } = filters
  const { data, error, isFetching, refetch } = useGetInvitationsQuery({
    companyId, page, size: INVITATIONS_PAGE_SIZE, status, role, sort, ...(email ? { email } : {}),
  })
  const actor = useActor()
  const canInvite = usePermission('MEMBERS_INVITE')
  const now = useNow(1000)
  const [dialog, setDialog] = useState<Dialog | null>(null)
  const [notice, setNotice] = useState<Notice | null>(null)

  function open(next: Dialog) {
    setNotice(null)
    setDialog(next)
  }
  function done(message: Notice) {
    setDialog(null)
    setNotice(message)
  }

  const inviteButton = <Button onClick={() => open({ kind: 'invite' })}>{t('newInvite')}</Button>
  const isPendingFilter = filters.statusParam === 'PENDING'

  let list
  if (error && !data) {
    list = (
      <Alert variant="error">
        <p>{getErrorMessage(error)}</p>
        <Button variant="link" onClick={() => void refetch()}>{common('retry')}</Button>
      </Alert>
    )
  } else if (!data) {
    list = (
      <div aria-busy="true">
        {Array.from({ length: SKELETON_CARDS }, (_, i) => (
          <article key={i} className={styles.invitation} aria-hidden="true">
            <span className={styles.skeletonLine} /><span className={styles.skeletonLine} />
          </article>
        ))}
        <span className="visually-hidden" role="status">{common('loading')}</span>
      </div>
    )
  } else if (data.items.length === 0) {
    list = isPendingFilter ? (
      <div className={styles.empty}>
        <p>{t('noPending')}</p>
        {canInvite && inviteButton}
      </div>
    ) : <div className={styles.empty}><p>{t('noInvitations')}</p></div>
  } else {
    list = (
      <div aria-busy={isFetching || undefined}>
        {data.items.map((invitation) => {
          const actions = actor ? getInvitationActions(actor, invitation, now) : { canRevoke: false, canResend: false }
          return (
            <article key={invitation.id} className={styles.invitation}>
              <strong>{invitation.email}</strong>
              <p>
                <InvitationStatusBadge status={invitation.status} /> · {ROLE_LABELS[invitation.role]} · {outcomeText(invitation)}
              </p>
              <div className={styles.invitationActions}>
                <Button variant="secondary" onClick={() => open({ kind: 'detail', invitation })}>{common('viewDetail')}</Button>
                <InvitationActionButtons invitation={invitation} actions={actions}
                  onResend={(i) => open({ kind: 'resend', invitation: i })} onRevoke={(i) => open({ kind: 'revoke', invitation: i })} />
              </div>
            </article>
          )
        })}
      </div>
    )
  }

  return (
    <Panel className={styles.panel}>
      <div className={styles.panelTitle}>
        <h2>{t('invitations')}</h2>
        <Can permission="MEMBERS_INVITE">{inviteButton}</Can>
      </div>
      <div className={styles.filters}>
        <SearchFilter label={t('searchByEmail')} maxLength={EMAIL_MAX} value={email}
          onChange={(value) => update({ email: value })} />
        <select aria-label={doc('status')} value={filters.statusParam} onChange={(e) => update({ status: e.target.value })}>
          {STATUS_OPTIONS.map((o) => <option key={o.value} value={o.value}>{o.label}</option>)}
        </select>
        <select aria-label={common('role')} value={role ?? ''} onChange={(e) => update({ role: e.target.value })}>
          <option value="">{t('allRoles')}</option>
          {ROLES.map((r) => <option key={r} value={r}>{ROLE_LABELS[r]}</option>)}
        </select>
        <select aria-label={t('order')} value={sort} onChange={(e) => update({ sort: e.target.value })}>
          {SORT_OPTIONS.map((o) => <option key={o.value} value={o.value}>{o.label}</option>)}
        </select>
      </div>
      {notice && <Alert variant={notice.variant}>{notice.text}</Alert>}
      {list}
      {data && data.totalElements > 0 && (
        <Pagination page={data} disabled={isFetching} onPageChange={(next) => update({ page: next })} />
      )}

      {dialog?.kind === 'detail' && (
        <InvitationDetailModal companyId={companyId} invitation={dialog.invitation} actor={actor}
          onResend={(i) => open({ kind: 'resend', invitation: i })} onRevoke={(i) => open({ kind: 'revoke', invitation: i })}
          onClose={() => setDialog(null)} onGone={() => done({ variant: 'error', text: t('invitationGone') })} />
      )}
      {dialog?.kind === 'revoke' && (
        <RevokeInvitationDialog companyId={companyId} invitation={dialog.invitation} onClose={() => setDialog(null)} onDone={done} />
      )}
      {dialog?.kind === 'resend' && (
        <ResendInvitationDialog companyId={companyId} invitation={dialog.invitation} onClose={() => setDialog(null)} onDone={done}
          onReplace={(i) => setDialog({ kind: 'invite', defaults: { email: i.email, role: i.role } })} />
      )}
      {dialog?.kind === 'invite' && (
        <InviteUserDialog companyId={companyId} actorRole={actor?.role} defaultValues={dialog.defaults}
          onClose={() => setDialog(null)}
          onSent={(sentTo) => {
            done({ variant: 'success', text: t('inviteSent', { email: sentTo }) })
            // So that the new invitation is seen.
            if (!isPendingFilter) update({ status: 'PENDING' })
          }} />
      )}
    </Panel>
  )
}
