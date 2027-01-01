import { useState } from 'react'
import { useNavigate } from 'react-router'
import { useAppDispatch } from '@/hooks/common/useAppDispatch'
import { selectCompany } from '@/services/company/lastCompany'
import { translator } from '@/shared/i18n'
import { formatDate } from '@/shared/lib/formatDate'
import { ROLE_LABELS, type MyCompanyBody } from '@/types/membership'
import { Button, onboardingStyles as s, Panel } from '@/components/ui'

const t = translator('onboarding')

/** More than this number of companies shows a search box (advisors with many clients). */
const SEARCH_THRESHOLD = 6

/** Companies the user can enter (`pages/onboarding/empresas-autorizadas.html`). */
export function CompanyList({ companies }: { companies: readonly MyCompanyBody[] }) {
  const [query, setQuery] = useState('')
  const dispatch = useAppDispatch()
  const navigate = useNavigate()
  // Two companies with the same name are different: they are not grouped; the key is always companyId.
  const term = query.trim().toLocaleLowerCase('es-DO')
  const visible = term ? companies.filter((company) => company.companyName.toLocaleLowerCase('es-DO').includes(term)) : companies
  return (
    <section aria-label={t('yourCompanies')}>
      {companies.length > SEARCH_THRESHOLD && (
        <input className={s.search} type="search" placeholder={t('searchCompany')} aria-label={t('searchCompany')}
          value={query} onChange={(event) => setQuery(event.target.value)} />
      )}
      {visible.map((company) => (
        <CompanyItem key={company.companyId} company={company}
          onSelect={() => { selectCompany(dispatch, company.companyId); navigate('/') }} />
      ))}
    </section>
  )
}

function CompanyItem({ company, onSelect }: { company: MyCompanyBody; onSelect: () => void }) {
  const headingId = `company-${company.companyId}`
  return (
    <Panel as="article" className={`${s.panel} ${s.company}`} aria-labelledby={headingId}>
      <h2 id={headingId}>{company.companyName}</h2>
      <p>{t('memberSince', { role: ROLE_LABELS[company.role], date: formatDate(company.joinedAt) })}</p>
      <Button variant="secondary" className={s.link} aria-describedby={headingId} onClick={onSelect}>
        {t('enterCompany')}
      </Button>
    </Panel>
  )
}
