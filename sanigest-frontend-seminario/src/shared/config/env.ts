const env = import.meta.env

function read(value: string | undefined, fallback: string): string {
  const trimmed = value?.trim()
  return trimmed ? trimmed : fallback
}

/** Se quita la barra final para que las rutas (`/companies/...`) no generen `//`. */
export const apiBaseUrl: string = read(env.VITE_API_URL, 'http://localhost:8082').replace(/\/+$/, '')

/** Cliente público con Authorization Code + PKCE S256 (ver infrastructure/keycloak/realm-sanigest.json del backend). */
export const keycloakConfig = {
  url: read(env.VITE_KEYCLOAK_URL, 'http://localhost:8080').replace(/\/+$/, ''),
  realm: read(env.VITE_KEYCLOAK_REALM, 'sanigest'),
  clientId: read(env.VITE_KEYCLOAK_CLIENT_ID, 'sanigest-local'),
} as const
