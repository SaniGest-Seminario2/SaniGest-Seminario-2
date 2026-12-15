/// <reference types="vite/client" />

interface ImportMetaEnv {
  /** URL del gateway REST; por defecto http://localhost:8082. */
  readonly VITE_API_URL?: string
  readonly VITE_KEYCLOAK_URL?: string
  readonly VITE_KEYCLOAK_REALM?: string
  readonly VITE_KEYCLOAK_CLIENT_ID?: string
}

interface ImportMeta {
  readonly env: ImportMetaEnv
}
