import { config, type IconDefinition } from '@fortawesome/fontawesome-svg-core'
import '@fortawesome/fontawesome-svg-core/styles.css'
import { FontAwesomeIcon } from '@fortawesome/react-fontawesome'

// Font Awesome's CSS goes in with the bundle (import above): without a <style> injected at runtime.
config.autoAddCss = false

/** Decorative icon: the text that goes with it already says the same. */
export function Icon({ icon, className }: { icon: IconDefinition; className?: string }) {
  return <FontAwesomeIcon icon={icon} className={className} aria-hidden="true" />
}
