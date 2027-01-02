import { useId, useState } from 'react'
import { useGetMeQuery } from '@/apis/session/sessionApi'
import { translator } from '@/shared/i18n'
import { Alert, Button, Panel, SelectField } from '@/components/ui'
import { useGetMembersQuery } from '@/apis/team/teamApi'
import { memberDisplayName } from '@/services/team/memberDisplayName'
import { TransferOwnershipDialog } from './TransferOwnershipDialog'
import styles from './team.module.css'

const t = translator('team')

/** Maximum the backend accepts per page; a small company should not have more active members than this. */
const MAX_PAGE_SIZE = 100

export function TransferOwnershipSection({ companyId, companyName }: { companyId: number; companyName: string }) {
  const { data: me } = useGetMeQuery()
  const { data, isLoading } = useGetMembersQuery({ companyId, page: 0, size: MAX_PAGE_SIZE, status: 'ACTIVE' })
  const [selected, setSelected] = useState('')
  const [confirming, setConfirming] = useState(false)
  const [done, setDone] = useState(false)
  const headingId = useId()

  const candidates = (data?.items ?? []).filter((member) => member.userId !== me?.id && member.status === 'ACTIVE')
  const target = candidates.find((member) => member.userId === selected)
  const memberLabel = (userId: string) => {
    const member = candidates.find((member) => member.userId === userId)
    return member ? memberDisplayName(member, me?.id).name : ''
  }

  return (
    <Panel aria-labelledby={headingId} className={styles.panel}>
      <h3 id={headingId} className={styles.sectionTitleFirst}>{t('transferOwnership')}</h3>
      <p className={styles.intro}>{t('transferIntro')}</p>
      {done && <Alert variant="success">{t('transferred')}</Alert>}
      {!done && (isLoading ? <p>{t('loadingMembers')}</p> : candidates.length === 0 ? (
        <p>{t('noCandidates')}</p>
      ) : (
        <form onSubmit={(event) => { event.preventDefault(); if (target) setConfirming(true) }} style={{ display: 'grid', gap: 16, maxWidth: 420 }}>
          <SelectField label={t('newOwner')} required value={selected} onChange={(event) => setSelected(event.target.value)}
            options={[{ value: '', label: t('chooseMember') }, ...candidates.map((member) => ({ value: member.userId, label: memberDisplayName(member, me?.id).name }))]} />
          <div><Button type="submit" variant="danger" disabled={!target}>{t('transferOwnership')}</Button></div>
        </form>
      ))}
      {target && (
        <TransferOwnershipDialog open={confirming} companyId={companyId} companyName={companyName}
          newOwnerUserId={target.userId} newOwnerLabel={memberLabel(target.userId)}
          onClose={() => setConfirming(false)}
          onTransferred={() => { setConfirming(false); setDone(true); setSelected('') }} />
      )}
    </Panel>
  )
}
