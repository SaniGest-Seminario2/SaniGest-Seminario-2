import { Link } from 'react-router'
import { logout } from '@/features/auth/keycloak'
import { useGetMyInvitationsQuery } from '@/features/session/sessionApi'
import { Alert, Button, ChoiceCard, OnboardingLayout, onboardingStyles as s } from '@/shared/ui'

/** `pages/onboarding/bienvenida.html`, sin "Acceder como asesor" ni el dashboard de demostración (no hay backend). */
export function WelcomePage() {
  const { data: invitations } = useGetMyInvitationsQuery()
  const pending = invitations?.length ?? 0
  return (
    <OnboardingLayout title="¡Bienvenido a SaniGest!" subtitle="Selecciona cómo deseas comenzar.">
      {pending > 0 && (
        <Alert variant="info">
          {pending === 1 ? 'Tienes 1 invitación pendiente.' : `Tienes ${pending} invitaciones pendientes.`}{' '}
          <Link to="/invitations">Ver invitaciones</Link>
        </Alert>
      )}
      <nav aria-label="Opciones de inicio">
        <ChoiceCard to="/companies/new" title="Registrar mi empresa" description="Crea un espacio para administrar tu negocio." />
        {/* Aceptar exige el token del correo: se va a la lista, donde también se puede pegar el enlace. */}
        <ChoiceCard to="/invitations" title="Unirme a una empresa" description="Acepta una invitación de tu equipo." />
      </nav>
      <Button variant="secondary" className={s.link} onClick={() => void logout()}>Cerrar sesión</Button>
    </OnboardingLayout>
  )
}
