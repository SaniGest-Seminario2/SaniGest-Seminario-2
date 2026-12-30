/// <reference types="vite/client" />

interface ImportMetaEnv {
  /** URL of the REST gateway; by default http://localhost:8082. */
  readonly VITE_API_URL?: string
  readonly VITE_KEYCLOAK_URL?: string
  readonly VITE_KEYCLOAK_REALM?: string
  readonly VITE_KEYCLOAK_CLIENT_ID?: string
  /** `"true"` shows the Configuración tab of Empresa y equipo. */
  readonly VITE_FEATURE_COMPANY_SETTINGS?: string
  /** `"false"` hides the list, the record and the edit of customers (on by default). The creation does not depend on the flag. */
  readonly VITE_FEATURE_CUSTOMERS?: string
  /** `"true"` shows suppliers (list, creation, record and edit) and their menu. */
  readonly VITE_FEATURE_SUPPLIERS?: string
  /** `"true"` shows products and services (list, creation, record and edit) and their menu. */
  readonly VITE_FEATURE_PRODUCTS?: string
  /** `"true"` simulates with MSW the reads and the edit of customers (only in development). */
  readonly VITE_MOCK_CUSTOMERS?: string
  /** `"true"` simulates with MSW the suppliers API (only in development). */
  readonly VITE_MOCK_SUPPLIERS?: string
  /** `"true"` simulates with MSW the products and services API (only in development). */
  readonly VITE_MOCK_PRODUCTS?: string
  /** `"true"` shows purchases and expenses (list, creation, record and edit of drafts) and their menu. */
  readonly VITE_FEATURE_PURCHASES?: string
  /** `"true"` simulates with MSW the purchases and expenses API (only in development). */
  readonly VITE_MOCK_PURCHASES?: string
  /** `"true"` shows invoicing (list, creation, record and edit of drafts) and its menu. */
  readonly VITE_FEATURE_INVOICES?: string
  /** `"true"` simulates with MSW the invoices API and, with it, the customer list (only in development). */
  readonly VITE_MOCK_INVOICES?: string
  /** Accounts receivable (proposed contract) and its standalone mock. */
  readonly VITE_FEATURE_RECEIVABLES?: string
  readonly VITE_MOCK_RECEIVABLES?: string
  readonly VITE_FEATURE_PAYABLES?: string
  readonly VITE_MOCK_PAYABLES?: string
  /** Sales (proposed contract) and its standalone mock. */
  readonly VITE_FEATURE_SALES?: string
  readonly VITE_MOCK_SALES?: string
  readonly VITE_FEATURE_DASHBOARD?: string
  readonly VITE_MOCK_DASHBOARD?: string
  readonly VITE_FEATURE_REPORTS?: string
  readonly VITE_MOCK_REPORTS?: string
  /** Cash register and collections (proposed contract) and its standalone mock. */
  readonly VITE_FEATURE_CASH?: string
  readonly VITE_MOCK_CASH?: string
  /** Assistant of the top bar and its mock. */
  readonly VITE_FEATURE_ASSISTANT?: string
  readonly VITE_MOCK_ASSISTANT?: string
}

interface ImportMeta {
  readonly env: ImportMetaEnv
}
