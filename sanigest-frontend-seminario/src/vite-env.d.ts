/// <reference types="vite/client" />

interface ImportMetaEnv {
  /** URL del gateway REST; por defecto http://localhost:8082. */
  readonly VITE_API_URL?: string
  readonly VITE_KEYCLOAK_URL?: string
  readonly VITE_KEYCLOAK_REALM?: string
  readonly VITE_KEYCLOAK_CLIENT_ID?: string
  /** `"true"` muestra la pestaña Configuración de Empresa y equipo. */
  readonly VITE_FEATURE_COMPANY_SETTINGS?: string
  /** `"true"` muestra el listado, la ficha y la edición de clientes. El alta no depende del flag. */
  readonly VITE_FEATURE_CUSTOMERS?: string
  /** `"true"` muestra proveedores (listado, alta, ficha y edición) y su menú. */
  readonly VITE_FEATURE_SUPPLIERS?: string
  /** `"true"` simula con MSW las lecturas y la edición de clientes (solo en desarrollo). */
  readonly VITE_MOCK_CUSTOMERS?: string
  /** `"true"` simula con MSW la API de proveedores (solo en desarrollo). */
  readonly VITE_MOCK_SUPPLIERS?: string
}

interface ImportMeta {
  readonly env: ImportMetaEnv
}
