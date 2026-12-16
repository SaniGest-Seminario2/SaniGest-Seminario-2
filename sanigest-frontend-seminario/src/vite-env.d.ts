/// <reference types="vite/client" />

interface ImportMetaEnv {
  /** URL del gateway REST; por defecto http://localhost:8082. */
  readonly VITE_API_URL?: string
  readonly VITE_KEYCLOAK_URL?: string
  readonly VITE_KEYCLOAK_REALM?: string
  readonly VITE_KEYCLOAK_CLIENT_ID?: string
  /** `"true"` muestra la pestaña Configuración de Empresa y equipo. */
  readonly VITE_FEATURE_COMPANY_SETTINGS?: string
  /** `"true"` muestra el alta de proveedores (`/suppliers/new`) y su menú. */
  readonly VITE_FEATURE_SUPPLIERS?: string
  /** `"true"` simula la API de proveedores con MSW en el navegador. */
  readonly VITE_MOCK_SUPPLIERS?: string
}

interface ImportMeta {
  readonly env: ImportMetaEnv
}
