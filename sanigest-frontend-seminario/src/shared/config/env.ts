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

/** `"true"` activa un flag y `"false"` lo apaga; ausente (o vacío) vale `fallback`. */
function flag(value: string | undefined, fallback = false): boolean {
  const normalized = value?.trim().toLowerCase()
  if (!normalized) return fallback
  return normalized === 'true'
}

/**
 * Flags de funcionalidades aún sin backend. Se leen al consultarlos (getters), no al cargar el módulo, para que los
 * tests puedan cambiarlos con `vi.stubEnv`; en el build Vite sustituye cada variable por su valor literal.
 */
export const featureFlags = {
  /** Pestaña "Configuración" en Empresa y equipo. Encendida por defecto: el backend ya la implementa. */
  get companySettings(): boolean {
    return flag(import.meta.env.VITE_FEATURE_COMPANY_SETTINGS, true)
  },
  /** Listado, ficha y edición de clientes. Apagados por defecto: el backend solo implementa el alta. */
  get customers(): boolean {
    return flag(import.meta.env.VITE_FEATURE_CUSTOMERS)
  },
  /**
   * Proveedores (rutas `/suppliers/...` y menú). Encendidos por defecto: los implementa purchasing-service
   * (contrato en docs/api/suppliers.md).
   */
  get suppliers(): boolean {
    return flag(import.meta.env.VITE_FEATURE_SUPPLIERS, true)
  },
  /**
   * Productos y servicios (rutas `/products/...` y menú). Encendidos por defecto: los implementa catalog-service
   * (contrato en docs/api/products.md).
   */
  get products(): boolean {
    return flag(import.meta.env.VITE_FEATURE_PRODUCTS, true)
  },
  /**
   * Compras y gastos (rutas `/purchases/...` y menú). Apagados por defecto: aún no hay backend; el contrato propuesto
   * está en src/features/purchases/api/contract.md.
   */
  get purchases(): boolean {
    return flag(import.meta.env.VITE_FEATURE_PURCHASES)
  },
  /**
   * Facturación (rutas `/invoices/...` y menú). Apagada por defecto: aún no hay backend; el contrato propuesto está en
   * src/features/invoices/api/contract.md.
   */
  get invoices(): boolean {
    return flag(import.meta.env.VITE_FEATURE_INVOICES)
  },
  /** Handlers de MSW de clientes (docs/api/customers-list.md) en el navegador. */
  get mockCustomers(): boolean {
    return flag(import.meta.env.VITE_MOCK_CUSTOMERS)
  },
  /** Handlers de MSW de proveedores (docs/api/suppliers.md) en el navegador. */
  get mockSuppliers(): boolean {
    return flag(import.meta.env.VITE_MOCK_SUPPLIERS)
  },
  /** Handlers de MSW de productos y servicios (docs/api/products.md) en el navegador. */
  get mockProducts(): boolean {
    return flag(import.meta.env.VITE_MOCK_PRODUCTS)
  },
  /** Handlers de MSW de compras y gastos (src/features/purchases/api/contract.md) en el navegador. */
  get mockPurchases(): boolean {
    return flag(import.meta.env.VITE_MOCK_PURCHASES)
  },
  /**
   * Handlers de MSW de facturas (src/features/invoices/api/contract.md) en el navegador, para trabajar sin
   * billing-service. También registra el mock de clientes: el formulario elige el cliente de ese listado.
   */
  get mockInvoices(): boolean {
    return flag(import.meta.env.VITE_MOCK_INVOICES)
  },
}
