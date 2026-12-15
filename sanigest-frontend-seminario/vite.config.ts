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
  // Keycloak (cliente sanigest-local) solo acepta el redirect http://localhost:3000/.
  server: { port: 3000, strictPort: true },
  test: {
    // Node por defecto; los *.test.tsx declaran `// @vitest-environment jsdom`.
    environment: 'node',
    setupFiles: ['./src/test/setupDom.ts'],
  },
})
