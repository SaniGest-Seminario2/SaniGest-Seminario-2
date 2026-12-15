import { useState } from 'react'
import { useNavigate } from 'react-router'
import { useAppDispatch } from '@/app/hooks'
import { logout } from '@/features/auth/keycloak'
import { selectCompany } from '@/features/company/lastCompany'
import { useGetMyCompaniesQuery } from '@/features/session/sessionApi'
import { getErrorMessage } from '@/shared/api'
import { formatDate } from '@/shared/lib/formatDate'
import { ROLE_LABELS, type MyCompanyBody } from '@/shared/types/session'
import { Alert, Button, EmptyState, LinkButton, OnboardingLayout, onboardingStyles as s, Panel, Spinner } from '@/shared/ui'

/** Más de este número de empresas muestra un buscador (asesores con muchos clientes). */
const SEARCH_THRESHOLD = 6

/** `pages/onboarding/empresas-autorizadas.html`, con los textos para miembros en vez de asesores. */
export function SelectCompanyPage() {
  const { data, error, isLoading, refetch } = useGetMyCompaniesQuery()
  const [query, setQuery] = useState('')
  const dispatch = useAppDispatch()
  const navigate = useNavigate()
  // Dos empresas con el mismo nombre son distintas: no se agrupan; la clave es siempre companyId.
  const companies = (data ?? []).filter((c) => c.membershipStatus === 'ACTIVE')
  const term = query.trim().toLocaleLowerCase('es-DO')
  const visible = term ? companies.filter((c) => c.companyName.toLocaleLowerCase('es-DO').includes(term)) : companies

  let content
  if (isLoading) {
    content = <Spinner label="Cargando empresas…" />
  } else if (error) {
    content = (
      <Alert variant="error">
        <p>{getErrorMessage(error)}</p>
        <Button variant="link" onClick={() => void refetch()}>Reintentar</Button>
      </Alert>
    )
  } else if (companies.length === 0) {
    content = <Panel className={s.panel}><EmptyState title="No tienes empresas activas" /></Panel>
  } else {
    content = (
      <>
        {companies.length > SEARCH_THRESHOLD && (
          <input className={s.search} type="search" placeholder="Buscar empresa" aria-label="Buscar empresa"
            value={query} onChange={(e) => setQuery(e.target.value)} />
        )}
        {visible.map((c) => (
          <CompanyItem key={c.companyId} company={c}
            onSelect={() => { selectCompany(dispatch, c.companyId); navigate('/') }} />
        ))}
      </>
    )
  }

  return (
    <OnboardingLayout title="Elige una empresa" subtitle="Selecciona la empresa con la que deseas trabajar.">
      {content}
      <LinkButton to="/companies/new" className={s.link}>Registrar otra empresa</LinkButton>
      <Button variant="secondary" className={s.link} onClick={() => void logout()}>Cerrar sesión</Button>
    </OnboardingLayout>
  )
}

function CompanyItem({ company, onSelect }: { company: MyCompanyBody; onSelect: () => void }) {
  const headingId = `company-${company.companyId}`
  const role = ROLE_LABELS[company.role]
  return (
    <Panel as="article" className={s.panel} aria-labelledby={headingId}>
      <h2 id={headingId}>{company.companyName}</h2>
      <p>{company.joinedAt ? `${role} · Miembro desde ${formatDate(company.joinedAt)}` : role}</p>
      <Button variant="secondary" className={s.link} aria-describedby={headingId} onClick={onSelect}>
        Acceder a empresa
      </Button>
    </Panel>
  )
}
