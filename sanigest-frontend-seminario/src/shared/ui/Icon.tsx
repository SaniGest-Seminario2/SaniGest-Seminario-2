import { config, type IconDefinition } from '@fortawesome/fontawesome-svg-core'
import '@fortawesome/fontawesome-svg-core/styles.css'
import { FontAwesomeIcon } from '@fortawesome/react-fontawesome'

// El CSS de Font Awesome entra con el bundle (import de arriba): sin <style> inyectado en tiempo de ejecución.
config.autoAddCss = false

/** Icono decorativo: el texto que lo acompaña ya dice lo mismo. */
export function Icon({ icon, className }: { icon: IconDefinition; className?: string }) {
  return <FontAwesomeIcon icon={icon} className={className} aria-hidden="true" />
}
