import { useState } from 'react'
import { useNavigate } from 'react-router'
import { useAppDispatch } from '@/app/hooks'
import { selectCompany } from '@/features/company/lastCompany'
import { translator } from '@/shared/i18n'
import { formatDate } from '@/shared/lib/formatDate'
import { ROLE_LABELS, type MyCompanyBody } from '@/shared/types/session'
import { Button, onboardingStyles as s, Panel } from '@/shared/ui'

const t = translator('onboarding')

/** Más de este número de empresas muestra un buscador (asesores con muchos clientes). */
const SEARCH_THRESHOLD = 6

/** Empresas a las que puede entrar el usuario (`pages/onboarding/empresas-autorizadas.html`). */
export function CompanyList({ companies }: { companies: readonly MyCompanyBody[] }) {
  const [query, setQuery] = useState('')
  const dispatch = useAppDispatch()
  const navigate = useNavigate()
  // Dos empresas con el mismo nombre son distintas: no se agrupan; la clave es siempre companyId.
  const term = query.trim().toLocaleLowerCase('es-DO')
  const visible = term ? companies.filter((c) => c.companyName.toLocaleLowerCase('es-DO').includes(term)) : companies
  return (
    <section aria-label={t('yourCompanies')}>
      {companies.length > SEARCH_THRESHOLD && (
        <input className={s.search} type="search" placeholder={t('searchCompany')} aria-label={t('searchCompany')}
          value={query} onChange={(e) => setQuery(e.target.value)} />
      )}
      {visible.map((c) => (
        <CompanyItem key={c.companyId} company={c}
          onSelect={() => { selectCompany(dispatch, c.companyId); navigate('/') }} />
      ))}
    </section>
  )
}

function CompanyItem({ company, onSelect }: { company: MyCompanyBody; onSelect: () => void }) {
  const headingId = `company-${company.companyId}`
  const role = ROLE_LABELS[company.role]
  return (
    <Panel as="article" className={`${s.panel} ${s.company}`} aria-labelledby={headingId}>
      <h2 id={headingId}>{company.companyName}</h2>
      <p>{company.joinedAt ? t('memberSince', { role, date: formatDate(company.joinedAt) }) : role}</p>
      <Button variant="secondary" className={s.link} aria-describedby={headingId} onClick={onSelect}>
        {t('enterCompany')}
      </Button>
    </Panel>
  )
}
