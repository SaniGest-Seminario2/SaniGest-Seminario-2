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
  /**
   * Listado y ficha de clientes (rutas `/customers` y `/customers/:id`, y su menú). Encendidos por defecto: los
   * implementa customer-service (docs/invoice-api.md del backend, sección de clientes).
   */
  get customers(): boolean {
    return flag(import.meta.env.VITE_FEATURE_CUSTOMERS, true)
  },
  /**
   * Edición de clientes (`PUT /customers/{id}`, ruta `/customers/:id/edit` y botón "Editar") e indicadores del listado
   * (`GET /customers/summary`). El backend aún no los tiene: solo se muestran con su flag o con VITE_MOCK_CUSTOMERS,
   * que simula todo el módulo, para no mezclar datos reales con datos de prueba en la misma pantalla.
   */
  get customersEdit(): boolean {
    return flag(import.meta.env.VITE_FEATURE_CUSTOMERS_EDIT) || flag(import.meta.env.VITE_MOCK_CUSTOMERS)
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
   * Facturación (rutas `/invoices/...` y menú). Sin valor queda apagada; `.env.example` la enciende: la implementa
   * billing-service (docs/invoice-api.md del backend).
   */
  get invoices(): boolean {
    return flag(import.meta.env.VITE_FEATURE_INVOICES)
  },
  /**
   * Ventas (rutas `/sales` y `/sales/:invoiceId`, y su menú): consulta de solo lectura de las facturas emitidas. La
   * implementa billing-service (docs/sale-api.md del backend; notas en src/features/sales/api/contract.md).
   */
  get sales(): boolean {
    return flag(import.meta.env.VITE_FEATURE_SALES)
  },
  /**
   * Handlers de MSW de ventas (docs/sale-api.md del backend) en el navegador; apagados por defecto, el mock queda para
   * los tests. Mock autónomo, con sus propias facturas (`FAC-95xxxx`): registra también el mock de clientes y "Ver
   * detalle" abre la ficha de la venta (esas facturas no existen en billing-service).
   */
  get mockSales(): boolean {
    return flag(import.meta.env.VITE_MOCK_SALES)
  },
  /**
   * Dashboard (ruta `/dashboard` y su menú): indicadores de ventas y compras de analytics-service (docs/analytics-api.md
   * del backend). Los datos son eventualmente consistentes: llegan por eventos.
   */
  get dashboard(): boolean {
    return flag(import.meta.env.VITE_FEATURE_DASHBOARD)
  },
  /** Handlers de MSW de analítica en el navegador; apagados por defecto, el mock queda para los tests. */
  get mockDashboard(): boolean {
    return flag(import.meta.env.VITE_MOCK_DASHBOARD)
  },
  /**
   * Cuentas por cobrar (rutas `/receivables/...` y menú), servidas por billing-service; contrato en
   * src/features/receivables/api/contract.md.
   */
  get receivables(): boolean {
    return flag(import.meta.env.VITE_FEATURE_RECEIVABLES)
  },
  /**
   * Cuentas por pagar (rutas `/payables/...` y menú). Apagadas por defecto: aún no hay backend; el contrato propuesto
   * está en src/features/payables/api/contract.md.
   */
  get payables(): boolean {
    return flag(import.meta.env.VITE_FEATURE_PAYABLES)
  },
  /**
   * Caja y cobros (rutas `/cash` y `/cash/sessions`, y su menú). Los implementa billing-service: contrato en
   * docs/cash-api.md del backend (notas en src/features/cash/api/contract.md).
   */
  get cash(): boolean {
    return flag(import.meta.env.VITE_FEATURE_CASH)
  },
  /**
   * Handlers de MSW de los turnos de caja (docs/cash-api.md del backend) en el navegador; apagados por defecto, el mock
   * queda para los tests. No toca `/receivables`:
   * cada cobro se registra como pagos de factura en cuentas por cobrar (real o su mock).
   */
  get mockCash(): boolean {
    return flag(import.meta.env.VITE_MOCK_CASH)
  },
  /**
   * Handlers de MSW de clientes (listado, ficha, resumen y edición) en el navegador. Enciende también
   * `customersEdit`: con el mock todo el módulo es simulado.
   */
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
  /**
   * Handlers de MSW de cuentas por cobrar y cobros (src/features/receivables/api/contract.md) en el navegador. Es un
   * mock autónomo, con sus propias facturas (`FAC-9xxxxx`): registra también el mock de clientes y desactiva los
   * enlaces a las facturas, que no existen en billing-service.
   */
  get mockReceivables(): boolean {
    return flag(import.meta.env.VITE_MOCK_RECEIVABLES)
  },
  /**
   * Handlers de MSW de cuentas por pagar y pagos (src/features/payables/api/contract.md) en el navegador. Mock autónomo,
   * con sus propias compras (`CMP-9xxxxx`) y los proveedores del mock de proveedores: lo registra también y desactiva
   * los enlaces a las compras, que no existen en purchasing-service.
   */
  get mockPayables(): boolean {
    return flag(import.meta.env.VITE_MOCK_PAYABLES)
  },
  /**
   * Ingresos y egresos (ruta `/movements` y su menú; billing-service, docs/movement-api.md del backend). Encendidos en
   * `.env.example`.
   */
  get movements(): boolean {
    return flag(import.meta.env.VITE_FEATURE_MOVEMENTS)
  },
  /**
   * Handlers de MSW de ingresos y egresos en el navegador; apagados por defecto, el mock queda para los tests. Sus
   * cobros y pagos no existen en billing-service ni en purchasing-service, así que "Consultar origen" va deshabilitado.
   */
  get mockMovements(): boolean {
    return flag(import.meta.env.VITE_MOCK_MOVEMENTS)
  },
  /**
   * Asistente (botón de la barra superior): preguntas sobre los datos de la empresa según el rol. Lo implementa
   * assistant-service (docs/assistant-api.md del backend). Encendido en `.env.example`.
   */
  get assistant(): boolean {
    return flag(import.meta.env.VITE_FEATURE_ASSISTANT)
  },
  /** Handlers de MSW del asistente: respuestas fijas, para ver el panel sin clave de IA. Apagados por defecto. */
  get mockAssistant(): boolean {
    return flag(import.meta.env.VITE_MOCK_ASSISTANT)
  },
}
