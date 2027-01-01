const env = import.meta.env

function readText(value: string | undefined, fallback: string): string {
  const trimmed = value?.trim()
  return trimmed ? trimmed : fallback
}

/** The trailing slash is removed so that the routes (`/companies/...`) do not generate `//`. */
export const apiBaseUrl: string = readText(env.VITE_API_URL, 'http://localhost:8082').replace(/\/+$/, '')

/** Public client with Authorization Code + PKCE S256 (see the backend's infrastructure/keycloak/realm-sanigest.json). */
export const keycloakConfig = {
  url: readText(env.VITE_KEYCLOAK_URL, 'http://localhost:8080').replace(/\/+$/, ''),
  realm: readText(env.VITE_KEYCLOAK_REALM, 'sanigest'),
  clientId: readText(env.VITE_KEYCLOAK_CLIENT_ID, 'sanigest-local'),
} as const

/** `"true"` activates a flag and `"false"` turns it off; absent (or empty) it is `fallback`. */
function readFlag(value: string | undefined, fallback = false): boolean {
  const normalized = value?.trim().toLowerCase()
  if (!normalized) return fallback
  return normalized === 'true'
}

/**
 * The app's modules: all on by default, because the image that is deployed (the backend's
 * infrastructure/edge/Dockerfile) is built without a `.env`; with `"false"` one is turned off. The `mock*` ones, on the
 * other hand, are off. They are read when queried (getters), not when the module loads, so that the tests can change
 * them with `vi.stubEnv`; in the build Vite replaces each variable with its literal value.
 */
export const featureFlags = {
  /**
   * Language selector in Mi perfil. Off by default until all the modules are translated (docs/i18n.md): with it off
   * the interface is always in Spanish.
   */
  get english(): boolean {
    return readFlag(import.meta.env.VITE_FEATURE_ENGLISH)
  },
  /** "Configuración" tab in Empresa y equipo. On by default: the backend already implements it. */
  get companySettings(): boolean {
    return readFlag(import.meta.env.VITE_FEATURE_COMPANY_SETTINGS, true)
  },
  /**
   * List, record and edit of customers (`/customers/...` routes and their menu). On by default:
   * customer-service implements them (the backend's docs/invoice-api.md, customers section).
   */
  get customers(): boolean {
    return readFlag(import.meta.env.VITE_FEATURE_CUSTOMERS, true)
  },
  /**
   * Suppliers (`/suppliers/...` routes and menu). On by default: purchasing-service implements them
   * (contract in docs/api/suppliers.md).
   */
  get suppliers(): boolean {
    return readFlag(import.meta.env.VITE_FEATURE_SUPPLIERS, true)
  },
  /**
   * Products and services (`/products/...` routes and menu). On by default: catalog-service implements them
   * (contract in docs/api/products.md).
   */
  get products(): boolean {
    return readFlag(import.meta.env.VITE_FEATURE_PRODUCTS, true)
  },
  /**
   * Purchases and expenses (`/purchases/...` routes and menu). purchasing-service implements them;
   * the contract is in src/apis/purchases/contract.md.
   */
  get purchases(): boolean {
    return readFlag(import.meta.env.VITE_FEATURE_PURCHASES, true)
  },
  /**
   * Invoicing (`/invoices/...` routes and menu). billing-service implements it (the backend's
   * docs/invoice-api.md).
   */
  get invoices(): boolean {
    return readFlag(import.meta.env.VITE_FEATURE_INVOICES, true)
  },
  /**
   * Sales (`/sales` and `/sales/:invoiceId` routes, and their menu): read-only query of the issued invoices.
   * billing-service implements it (the backend's docs/sale-api.md; notes in src/apis/sales/contract.md).
   */
  get sales(): boolean {
    return readFlag(import.meta.env.VITE_FEATURE_SALES, true)
  },
  /**
   * MSW handlers for sales (the backend's docs/sale-api.md) in the browser; off by default, the mock stays for the
   * tests. Standalone mock, with its own invoices (`FAC-95xxxx`): it also registers the customer mock and "Ver
   * detalle" opens the sale's record (those invoices do not exist in billing-service).
   */
  get mockSales(): boolean {
    return readFlag(import.meta.env.VITE_MOCK_SALES)
  },
  /**
   * Dashboard (`/dashboard` route and its menu): analytics-service's sales and purchases indicators (the backend's
   * docs/analytics-api.md). The data is eventually consistent: it arrives through events.
   */
  get dashboard(): boolean {
    return readFlag(import.meta.env.VITE_FEATURE_DASHBOARD, true)
  },
  /** MSW handlers for analytics in the browser; off by default, the mock stays for the tests. */
  get mockDashboard(): boolean {
    return readFlag(import.meta.env.VITE_MOCK_DASHBOARD)
  },
  /** Financial reports (`/reports/...` routes and menu): analytics-service and billing-service (the backend's docs/report-api.md). */
  get reports(): boolean {
    return readFlag(import.meta.env.VITE_FEATURE_REPORTS, true)
  },
  /** MSW handlers for the financial reports in the browser; off by default, the mock stays for the tests. */
  get mockReports(): boolean {
    return readFlag(import.meta.env.VITE_MOCK_REPORTS)
  },
  /**
   * Accounts receivable (`/receivables/...` routes and menu), served by billing-service; contract
   * in src/apis/receivables/contract.md.
   */
  get receivables(): boolean {
    return readFlag(import.meta.env.VITE_FEATURE_RECEIVABLES, true)
  },
  /**
   * Accounts payable (`/payables/...` routes and menu). purchasing-service implements them; the
   * contract is in src/apis/payables/contract.md.
   */
  get payables(): boolean {
    return readFlag(import.meta.env.VITE_FEATURE_PAYABLES, true)
  },
  /**
   * Cash register and collections (`/cash` and `/cash/sessions` routes, and their menu). billing-service
   * implements them: contract in the backend's docs/cash-api.md (notes in
   * src/apis/cash/contract.md).
   */
  get cash(): boolean {
    return readFlag(import.meta.env.VITE_FEATURE_CASH, true)
  },
  /**
   * MSW handlers for the cash register shifts (the backend's docs/cash-api.md) in the browser; off by default, the mock
   * stays for the tests. It does not touch `/receivables`:
   * each collection is recorded as invoice payments in accounts receivable (real or its mock).
   */
  get mockCash(): boolean {
    return readFlag(import.meta.env.VITE_MOCK_CASH)
  },
  /**
   * MSW handlers for customers (list, record, summary and edit) in the browser. It also turns on the
   * list's indicators (`GET /customers/summary`), which the backend does not have yet.
   */
  get mockCustomers(): boolean {
    return readFlag(import.meta.env.VITE_MOCK_CUSTOMERS)
  },
  /** MSW handlers for suppliers (docs/api/suppliers.md) in the browser. */
  get mockSuppliers(): boolean {
    return readFlag(import.meta.env.VITE_MOCK_SUPPLIERS)
  },
  /** MSW handlers for products and services (docs/api/products.md) in the browser. */
  get mockProducts(): boolean {
    return readFlag(import.meta.env.VITE_MOCK_PRODUCTS)
  },
  /** MSW handlers for purchases and expenses (src/apis/purchases/contract.md) in the browser. */
  get mockPurchases(): boolean {
    return readFlag(import.meta.env.VITE_MOCK_PURCHASES)
  },
  /**
   * MSW handlers for invoices (src/apis/invoices/contract.md) in the browser, to work without
   * billing-service. It also registers the customer mock: the form chooses the customer from that list.
   */
  get mockInvoices(): boolean {
    return readFlag(import.meta.env.VITE_MOCK_INVOICES)
  },
  /**
   * MSW handlers for accounts receivable and collections (src/apis/receivables/contract.md) in the browser.
   * It is a standalone mock, with its own invoices (`FAC-9xxxxx`): it also registers the customer mock and disables
   * the links to the invoices, which do not exist in billing-service.
   */
  get mockReceivables(): boolean {
    return readFlag(import.meta.env.VITE_MOCK_RECEIVABLES)
  },
  /**
   * MSW handlers for accounts payable and payments (src/apis/payables/contract.md) in the browser. Standalone
   * mock, with its own purchases (`CMP-9xxxxx`) and the suppliers of the supplier mock: it registers that one too and
   * disables the links to the purchases, which do not exist in purchasing-service.
   */
  get mockPayables(): boolean {
    return readFlag(import.meta.env.VITE_MOCK_PAYABLES)
  },
  /**
   * Income and expenses (`/movements` route and its menu; billing-service, the backend's
   * docs/movement-api.md).
   */
  get movements(): boolean {
    return readFlag(import.meta.env.VITE_FEATURE_MOVEMENTS, true)
  },
  /**
   * MSW handlers for income and expenses in the browser; off by default, the mock stays for the tests. Its collections
   * and payments do not exist in billing-service or in purchasing-service, so "Consultar origen" is disabled.
   */
  get mockMovements(): boolean {
    return readFlag(import.meta.env.VITE_MOCK_MOVEMENTS)
  },
  /**
   * Assistant (button in the top bar): questions about the company's data according to the role.
   * assistant-service implements it (the backend's docs/assistant-api.md).
   */
  get assistant(): boolean {
    return readFlag(import.meta.env.VITE_FEATURE_ASSISTANT, true)
  },
  /** MSW handlers for the assistant: fixed answers, to see the panel without an AI key. Off by default. */
  get mockAssistant(): boolean {
    return readFlag(import.meta.env.VITE_MOCK_ASSISTANT)
  },
}
