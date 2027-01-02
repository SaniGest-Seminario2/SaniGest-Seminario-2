import { zodResolver } from '@hookform/resolvers/zod'
import { useEffect, useState } from 'react'
import { useForm } from 'react-hook-form'
import { z } from 'zod'
import {
  clearAccountAction, peekAccountAction, type AccountAction, type AccountActionResult,
} from '@/services/auth/accountAction'
import { startAccountAction } from '@/services/auth/keycloak'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { useRole } from '@/hooks/company/usePermission'
import { useGetMeQuery, useGetMyCompaniesQuery } from '@/apis/session/sessionApi'
import { getErrorMessage } from '@/errors/apiError'
import { featureFlags } from '@/shared/config/env'
import { UnsavedChangesDialog } from '@/components/common/UnsavedChangesDialog'
import { Toast } from '@/components/common/Toast'
import { useToast } from '@/hooks/common/useToast'
import { applyServerErrors } from '@/errors/applyServerErrors'
import { optionalPhone } from '@/shared/forms/fieldSchemas'
import { useSingleSubmit } from '@/hooks/common/useSingleSubmit'
import { formatDate } from '@/shared/lib/formatDate'
import { initials } from '@/shared/lib/initials'
import { runAfterUnsavedCheck } from '@/shared/lib/unsavedChanges'
import { ROLE_LABELS, type UserBody } from '@/types/membership'
import { Alert, Button, DetailList, PageHeader, Panel, SelectField, Spinner, StatusBadge, TextField } from '@/components/ui'
import { ChangePasswordDialog } from '@/components/profile/ChangePasswordDialog'
import { useUpdateMeMutation } from '@/apis/profile/profileApi'
import styles from './ProfilePage.module.css'
import { language, languageOf, LOCALES, switchLanguage, translator } from '@/shared/i18n'

const common = translator('common')
const t = translator('profile')

/** Each language is named in its own language: whoever looks for it may not understand the current one. */
const LANGUAGE_OPTIONS = [
  { value: '', label: t('companyLanguage') },
  // eslint-disable-next-line no-restricted-syntax -- they are not translated
  { value: LOCALES.es, label: 'Español' }, { value: LOCALES.en, label: 'English' },
]

const ACTION_DONE: Readonly<Record<AccountAction, string>> = {
  UPDATE_PROFILE: t('nameUpdated'),
}

/** The user's data. The phone number is stored in SaniGest; the name is changed in Keycloak. */
export function ProfilePage() {
  const { data: me, error, isLoading, refetch } = useGetMeQuery()
  return (
    <>
      <PageHeader title={t('title')} />
      <ActionNotice />
      {me ? <ProfileContent me={me} /> : isLoading ? <Spinner label={t('loading')} /> : (
        <Alert variant="error">
          <p>{getErrorMessage(error)}</p>
          <Button variant="link" onClick={() => void refetch()}>{common('retry')}</Button>
        </Alert>
      )}
    </>
  )
}

/** Result of what was just done in Keycloak; it is shown only once. Canceling needs no notice. */
function ActionNotice() {
  const [result] = useState<AccountActionResult | null>(peekAccountAction)
  useEffect(clearAccountAction, [])
  if (result === null || result.status === 'cancelled') return null
  return result.status === 'success'
    ? <Alert variant="success">{ACTION_DONE[result.action]}</Alert>
    : <Alert variant="error">{t('actionFailed')}</Alert>
}

function ProfileContent({ me }: { me: UserBody }) {
  const companyId = useActiveCompanyId()
  const { data: companies } = useGetMyCompaniesQuery()
  const role = useRole()
  const [leaving, setLeaving] = useState(false)
  const [leaveFailed, setLeaveFailed] = useState(false)
  const company = companies?.find((company) => company.companyId === companyId)
  const fullName = `${me.firstName} ${me.lastName}`.trim()

  function openKeycloak(action: AccountAction) {
    runAfterUnsavedCheck(() => {
      setLeaveFailed(false)
      setLeaving(true)
      startAccountAction(action).catch(() => {
        setLeaving(false)
        setLeaveFailed(true)
      })
    })
  }

  return (
    <>
      {leaveFailed && <Alert variant="error">{t('authUnavailable')}</Alert>}
      <Panel className={styles.panel}>
        <div className={styles.head}>
          <div className={styles.avatar} aria-hidden="true">{initials(`${me.firstName.trim()[0] ?? ''} ${me.lastName.trim()[0] ?? ''}`)}</div>
          <div className={styles.identity}>
            <h2>{fullName}</h2>
            <p>{me.email}</p>
          </div>
          <Button variant="secondary" disabled={leaving} onClick={() => openKeycloak('UPDATE_PROFILE')}>{t('changeName')}</Button>
        </div>
        <h3>{t('accountInfo')}</h3>
        <DetailList items={[
          { label: t('email'), value: <>{me.email} {me.emailVerified && <StatusBadge>{t('verified')}</StatusBadge>}</> },
          { label: t('activeCompany'), value: company?.companyName },
          { label: t('companyRole'), value: role && ROLE_LABELS[role] },
          { label: t('memberSince'), value: formatDate(me.createdAt) },
        ]} />
        <p className={styles.note}>{t('emailNote')}</p>
      </Panel>

      <ContactPanel phone={me.phone ?? ''} />

      {featureFlags.english && <LanguagePanel chosen={me.locale} companyLanguage={company?.language} />}

      <SecurityPanel email={me.email} />
    </>
  )
}

/**
 * It is saved on the user, so that it applies on all their devices, and reloads the page with the new language. Until they
 * choose one, theirs is the company's.
 */
function LanguagePanel({ chosen, companyLanguage }: { chosen: string; companyLanguage: string | undefined }) {
  const [updateMe] = useUpdateMeMutation()
  const [notice, setNotice] = useState<string | null>(null)
  const [change, saving] = useSingleSubmit(async (next: string) => {
    setNotice(null)
    try {
      await updateMe({ locale: next || null }).unwrap()
      const wanted = next || companyLanguage
      const changes = ![null, language].includes(languageOf(wanted))
      if (changes && !switchLanguage(wanted)) setNotice(t('languageBlocked'))
    } catch (error) {
      setNotice(getErrorMessage(error))
    }
  })
  return (
    <Panel className={styles.panel}>
      <h3>{t('language')}</h3>
      {notice && <Alert variant="error">{notice}</Alert>}
      <SelectField label={t('language')} hint={t('languageNote')} options={LANGUAGE_OPTIONS} value={chosen} disabled={saving}
        onChange={(event) => {
          const next = event.target.value
          runAfterUnsavedCheck(() => void change(next))
        }} />
    </Panel>
  )
}

function SecurityPanel({ email }: { email: string }) {
  const [open, setOpen] = useState(false)
  const [toast, showToast] = useToast()
  return (
    <Panel className={styles.panel}>
      <h3>{t('security')}</h3>
      <p className={styles.note}>{t('securityNote')}</p>
      <Button variant="secondary" onClick={() => setOpen(true)}>{t('changePassword')}</Button>
      {open && (
        <ChangePasswordDialog email={email} onClose={() => setOpen(false)} onChanged={() => {
          setOpen(false)
          showToast(t('passwordUpdated'))
        }} />
      )}
      <Toast {...toast} />
    </Panel>
  )
}

const contactSchema = z.object({ phone: optionalPhone })
type ContactForm = z.infer<typeof contactSchema>

function ContactPanel({ phone }: { phone: string }) {
  const [updateMe] = useUpdateMeMutation()
  const [notice, setNotice] = useState<string | null>(null)
  const [toast, showToast] = useToast()
  const { register, handleSubmit, reset, setError, formState: { errors, isDirty } } = useForm<ContactForm>({
    resolver: zodResolver(contactSchema), defaultValues: { phone },
  })
  const [submit, saving] = useSingleSubmit(async (values: ContactForm) => {
    setNotice(null)
    try {
      const saved = await updateMe({ phone: values.phone || null }).unwrap()
      reset({ phone: saved.phone ?? '' })
      showToast(t('phoneUpdated'))
    } catch (error) {
      setNotice(applyServerErrors(error, setError, ['phone']))
    }
  })

  return (
    <Panel className={styles.panel}>
      <h3>{t('contact')}</h3>
      {notice && <Alert variant="error">{notice}</Alert>}
      <form className={styles.form} onSubmit={(event) => void handleSubmit(submit)(event)} noValidate>
        <TextField label={t('phone')} type="tel" autoComplete="tel" placeholder="809-555-1234" hint={t('phoneHint')}
          {...register('phone')} error={errors.phone?.message} />
        <Button type="submit" loading={saving} loadingText={common('saving')} disabled={!isDirty}>{common('saveChanges')}</Button>
      </form>
      <UnsavedChangesDialog when={isDirty} />
      <Toast {...toast} />
    </Panel>
  )
}
