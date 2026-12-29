import { useState } from 'react'
import { Link } from 'react-router'
import { usePlatformAccess } from '@/features/platform/platformAccess'
import { useGetMeQuery, useGetMyInvitationsQuery } from '@/features/session/sessionApi'
import { getErrorMessage } from '@/shared/api'
import { translator } from '@/shared/i18n'
import { Alert, Button, EmptyState, LinkButton, OnboardingLayout, onboardingStyles as s, Panel, Spinner } from '@/shared/ui'
import { InvitationItem, type InvitationNotice } from './InvitationItem'
import { InvitationLinkInput } from './InvitationLinkInput'

const t = translator('onboarding')
const common = translator('common')

export function MyInvitationsPage() {
  const { data, error, isLoading, refetch } = useGetMyInvitationsQuery()
  const { data: me } = useGetMeQuery()
  const platform = usePlatformAccess() !== 'none'
  const [notice, setNotice] = useState<InvitationNotice | null>(null)

  let content
  if (isLoading) {
    content = <Spinner label={t('loadingInvitations')} />
  } else if (error) {
    content = (
      <Alert variant="error">
        <p>{getErrorMessage(error)}</p>
        <Button variant="link" onClick={() => void refetch()}>{common('retry')}</Button>
      </Alert>
    )
  } else if (!data || data.length === 0) {
    content = (
      <Panel className={s.panel}>
        <EmptyState title={t('noInvitations')}
          description={me
            ? t('askInviteTo', { email: me.email })
            : t('askInvite')}
          action={platform ? undefined : <Link to="/companies/new">{t('registerCompany')}</Link>} />
      </Panel>
    )
  } else {
    content = (
      <>
        {data.map((invitation) => (
          <InvitationItem key={invitation.invitationId} invitation={invitation} onResult={setNotice} />
        ))}
      </>
    )
  }

  return (
    <OnboardingLayout title={t('myInvitations')} subtitle={t('myInvitationsText')}>
      {notice && <Alert variant={notice.variant}>{notice.text}</Alert>}
      {content}
      <Panel className={s.panel}>
        <InvitationLinkInput />
      </Panel>
      <LinkButton to="/" className={s.link}>{common('back')}</LinkButton>
    </OnboardingLayout>
  )
}
