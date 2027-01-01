import { useState } from 'react'
import { Link } from 'react-router'
import { usePlatformAccess } from '@/hooks/auth/usePlatformAccess'
import { useGetMeQuery, useGetMyInvitationsQuery } from '@/apis/session/sessionApi'
import { getErrorMessage } from '@/errors/apiError'
import { translator } from '@/shared/i18n'
import { Alert, Button, EmptyState, LinkButton, OnboardingLayout, onboardingStyles as s, Panel, Spinner } from '@/components/ui'
import { InvitationItem, type InvitationNotice } from '@/components/invitations/InvitationItem'
import { InvitationLinkInput } from '@/components/invitations/InvitationLinkInput'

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
