/// <reference types="vitest/config" />
import { fileURLToPath, URL } from 'node:url'
import react from '@vitejs/plugin-react'
import { defineConfig } from 'vite'

// https://vite.dev/config/
export default defineConfig({
  devtools: {
    // Remove this `apply` property to enable devtools for build as well
    apply: 'serve',
  },
  plugins: [react()],
  resolve: {
    alias: { '@': fileURLToPath(new URL('./src', import.meta.url)) },
  },
  // Keycloak (client sanigest-local) only accepts the redirect http://localhost:3000/.
  server: { port: 3000, strictPort: true },
  test: {
    // Node by default; the *.test.tsx files declare `// @vitest-environment jsdom`.
    environment: 'node',
    setupFiles: ['./src/test/setupDom.ts'],
    // The flags do not depend on each person's .env.local: off, and each test turns them on with `vi.stubEnv`.
    env: {
      VITE_FEATURE_ENGLISH: 'false',
      VITE_FEATURE_COMPANY_SETTINGS: 'false', VITE_FEATURE_CUSTOMERS: 'false',
      VITE_FEATURE_SUPPLIERS: 'false',
      VITE_FEATURE_PRODUCTS: 'false', VITE_MOCK_PRODUCTS: 'false',
      VITE_MOCK_CUSTOMERS: 'false', VITE_MOCK_SUPPLIERS: 'false',
      VITE_FEATURE_PURCHASES: 'false', VITE_MOCK_PURCHASES: 'false',
      VITE_FEATURE_INVOICES: 'false', VITE_MOCK_INVOICES: 'false',
      VITE_FEATURE_SALES: 'false', VITE_MOCK_SALES: 'false',
      VITE_FEATURE_DASHBOARD: 'false', VITE_MOCK_DASHBOARD: 'false',
      VITE_FEATURE_RECEIVABLES: 'false', VITE_MOCK_RECEIVABLES: 'false',
      VITE_FEATURE_PAYABLES: 'false', VITE_MOCK_PAYABLES: 'false',
      VITE_FEATURE_CASH: 'false', VITE_MOCK_CASH: 'false',
      VITE_FEATURE_MOVEMENTS: 'false', VITE_MOCK_MOVEMENTS: 'false',
      VITE_FEATURE_ASSISTANT: 'false', VITE_MOCK_ASSISTANT: 'false',
    },
  },
})
