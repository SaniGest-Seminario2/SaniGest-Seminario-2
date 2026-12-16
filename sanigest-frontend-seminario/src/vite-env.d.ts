/// <reference types="vite/client" />

interface ImportMetaEnv {
  /** URL del gateway REST; por defecto http://localhost:8082. */
  readonly VITE_API_URL?: string
  readonly VITE_KEYCLOAK_URL?: string
  readonly VITE_KEYCLOAK_REALM?: string
  readonly VITE_KEYCLOAK_CLIENT_ID?: string
  /** `"true"` muestra la pestaña Configuración de Empresa y equipo. */
  readonly VITE_FEATURE_COMPANY_SETTINGS?: string
}

interface ImportMeta {
  readonly env: ImportMetaEnv
}
