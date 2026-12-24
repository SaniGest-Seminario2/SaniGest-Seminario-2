/// <reference types="vite/client" />

interface ImportMetaEnv {
  /** URL del gateway REST; por defecto http://localhost:8082. */
  readonly VITE_API_URL?: string
  readonly VITE_KEYCLOAK_URL?: string
  readonly VITE_KEYCLOAK_REALM?: string
  readonly VITE_KEYCLOAK_CLIENT_ID?: string
  /** `"true"` muestra la pestaña Configuración de Empresa y equipo. */
  readonly VITE_FEATURE_COMPANY_SETTINGS?: string
  /** `"false"` oculta el listado y la ficha de clientes (encendidos por defecto). El alta no depende del flag. */
  readonly VITE_FEATURE_CUSTOMERS?: string
  /** `"true"` muestra la edición de clientes y los indicadores del listado (aún sin backend). */
  readonly VITE_FEATURE_CUSTOMERS_EDIT?: string
  /** `"true"` muestra proveedores (listado, alta, ficha y edición) y su menú. */
  readonly VITE_FEATURE_SUPPLIERS?: string
  /** `"true"` muestra productos y servicios (listado, alta, ficha y edición) y su menú. */
  readonly VITE_FEATURE_PRODUCTS?: string
  /** `"true"` simula con MSW las lecturas y la edición de clientes (solo en desarrollo). */
  readonly VITE_MOCK_CUSTOMERS?: string
  /** `"true"` simula con MSW la API de proveedores (solo en desarrollo). */
  readonly VITE_MOCK_SUPPLIERS?: string
  /** `"true"` simula con MSW la API de productos y servicios (solo en desarrollo). */
  readonly VITE_MOCK_PRODUCTS?: string
  /** `"true"` muestra compras y gastos (listado, alta, ficha y edición de borradores) y su menú. */
  readonly VITE_FEATURE_PURCHASES?: string
  /** `"true"` simula con MSW la API de compras y gastos (solo en desarrollo). */
  readonly VITE_MOCK_PURCHASES?: string
  /** `"true"` muestra facturación (listado, alta, ficha y edición de borradores) y su menú. */
  readonly VITE_FEATURE_INVOICES?: string
  /** `"true"` simula con MSW la API de facturas y, con ella, el listado de clientes (solo en desarrollo). */
  readonly VITE_MOCK_INVOICES?: string
  /** Cuentas por cobrar (contrato propuesto) y su mock autónomo. */
  readonly VITE_FEATURE_RECEIVABLES?: string
  readonly VITE_MOCK_RECEIVABLES?: string
  readonly VITE_FEATURE_PAYABLES?: string
  readonly VITE_MOCK_PAYABLES?: string
  /** Ventas (contrato propuesto) y su mock autónomo. */
  readonly VITE_FEATURE_SALES?: string
  readonly VITE_MOCK_SALES?: string
  readonly VITE_FEATURE_DASHBOARD?: string
  readonly VITE_MOCK_DASHBOARD?: string
  /** Caja y cobros (contrato propuesto) y su mock autónomo. */
  readonly VITE_FEATURE_CASH?: string
  readonly VITE_MOCK_CASH?: string
  /** Asistente de la barra superior y su mock. */
  readonly VITE_FEATURE_ASSISTANT?: string
  readonly VITE_MOCK_ASSISTANT?: string
}

interface ImportMeta {
  readonly env: ImportMetaEnv
}
