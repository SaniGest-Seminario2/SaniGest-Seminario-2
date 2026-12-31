import { useEffect } from 'react'
import { useAppSelector } from '@/app/hooks'
import { peekAccountAction } from '@/features/auth/accountAction'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { featureFlags } from '@/shared/config/env'
import { languageOf, setPaperLanguage, switchLanguage } from '@/shared/i18n'
import { useGetMeQuery, useGetMyCompaniesQuery } from './sessionApi'

/**
 * Puts the application in the language chosen by the user or, if they have not chosen one, in that of the active company.
 * It runs again on switching company and when the company changes its language. What is printed goes in that of the company.
 */
export function useApplyLanguage(ready: boolean): void {
  const skip = !ready || !featureFlags.english
  const companyId = useAppSelector(selectActiveCompanyId)
  const { data: me } = useGetMeQuery(undefined, { skip })
  const { data: companies } = useGetMyCompaniesQuery(undefined, { skip })
  const company = companies?.find((c) => c.companyId === companyId)
  const wanted = me && (languageOf(me.locale) === null ? company?.language : me.locale)
  useEffect(() => {
    // On return from Keycloak it is not reloaded: the action's result would be lost.
    if (!skip && wanted !== undefined && peekAccountAction() === null) switchLanguage(wanted)
  }, [skip, wanted])
  useEffect(() => setPaperLanguage(company?.language), [company?.language])
}
