import { useState } from 'react'
import { Navigate } from 'react-router'
import { logout } from '@/features/auth/keycloak'
import { CLIENTS_PATH, clientsOf } from '@/features/clients/model/useClients'
import { InvitationItem, type InvitationNotice } from '@/features/invitations/InvitationItem'
import { usePlatformAccess } from '@/features/platform/platformAccess'
import { useGetMyCompaniesQuery, useGetMyInvitationsQuery } from '@/features/session/sessionApi'
import { getErrorMessage } from '@/shared/api'
import { Alert, Button, ChoiceCard, OnboardingLayout, onboardingStyles as s, Spinner } from '@/shared/ui'
import { CompanyList } from './CompanyList'

/**
 * Inicio sin empresa activa, y "Mis empresas" desde el menú de usuario: entrar a una empresa propia o registrar otra.
 * De `pages/onboarding/bienvenida.html`, sin "Acceder como asesor" ni el dashboard de demostración (no hay backend).
 *
 * No hay opción de "unirse": la invitación llega por correo. Las pendientes sí se muestran, y primero: quien se registró
 * por una suele llegar aquí desde el correo de verificación, en otra pestaña que no conserva el enlace.
 */
export function WelcomePage() {
  const { data, error, isLoading, refetch } = useGetMyCompaniesQuery()
  const { data: invitations } = useGetMyInvitationsQuery()
  const [notice, setNotice] = useState<InvitationNotice | null>(null)
  const platform = usePlatformAccess() !== 'none'
  const pending = invitations?.length ?? 0
  const companies = (data ?? []).filter((c) => c.membershipStatus === 'ACTIVE')
  const hasCompanies = companies.length > 0

  // Una cuenta de SaniGest no registra empresas: si no la han invitado a ninguna, aquí no hay nada que elegir.
  if (platform && data && invitations && !hasCompanies && pending === 0 && !notice) return <Navigate to="/platform" replace />

  return (
    <OnboardingLayout title="¡Bienvenido a SaniGest!"
      subtitle={hasCompanies ? 'Elige la empresa con la que deseas trabajar.' : platform ? undefined : 'Registra tu empresa para comenzar.'}>
      {notice && <Alert variant={notice.variant}>{notice.text}</Alert>}
      {pending > 0 && (
        <Alert variant="info">
          {pending === 1 ? 'Tienes 1 invitación pendiente.' : `Tienes ${pending} invitaciones pendientes.`}
        </Alert>
      )}
      {invitations?.map((invitation) => (
        <InvitationItem key={invitation.invitationId} invitation={invitation} onResult={setNotice} />
      ))}
      {isLoading && <Spinner label="Cargando empresas…" />}
      {error && (
        <Alert variant="error">
          <p>{getErrorMessage(error)}</p>
          <Button variant="link" onClick={() => void refetch()}>Reintentar</Button>
        </Alert>
      )}
      {clientsOf(data).length > 0 && (
        <ChoiceCard to={CLIENTS_PATH} title="Mis clientes" description="Qué falta por declarar en cada empresa que llevas como contador." />
      )}
      {hasCompanies && <CompanyList companies={companies} />}
      {!isLoading && (
        <nav aria-label="Opciones de inicio">
          {platform
            ? <ChoiceCard to="/platform" title="Panel de plataforma" description="Empresas, suscripciones y cobros de SaniGest." />
            : <ChoiceCard to="/companies/new" title={hasCompanies ? 'Registrar otra empresa' : 'Registrar mi empresa'}
                description="Crea un espacio para administrar tu negocio." />}
        </nav>
      )}
      <Button variant="secondary" className={s.link} onClick={() => void logout()}>Cerrar sesión</Button>
    </OnboardingLayout>
  )
}
