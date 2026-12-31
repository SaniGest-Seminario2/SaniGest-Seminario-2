import js from '@eslint/js'
import globals from 'globals'
import reactHooks from 'eslint-plugin-react-hooks'
import reactRefresh from 'eslint-plugin-react-refresh'
import tseslint from 'typescript-eslint'
import { defineConfig, globalIgnores } from 'eslint/config'
import { moduleBoundaries } from './eslint-rules/moduleBoundaries.js'

const USE_T = 'Untranslated visible text: it belongs in src/shared/i18n (docs/i18n.md).'
const TEXT_PROPS = 'label|title|description|placeholder|hint|caption|aria-label|aria-valuetext|loadingText|confirmLabel|cancelLabel|emptyText|noResultsText|actionsHeader|subtitle|message|noun'

/** In Spanish on purpose: what goes on paper and names that are data or that are in Spanish at the DGII. */
const SPANISH = ['src/features/invoices/PrintedReceipt.tsx', 'src/features/invoices/model/printedTexts.ts', 'src/features/invoices/model/electronicMessage.ts',
  'src/features/pos/model/walkIn.ts',
  'src/features/movements/model/serverTexts.ts', 'src/features/reports/model/officialTexts.ts', 'src/features/reports/model/it1.ts']

/** What is already translated. Each module is added here in the same PR that translates it. */
const TRANSLATED = [
  'src/features/cash/**', 'src/features/profile/**', 'src/features/session/**',
  'src/features/invoices/**', 'src/features/pos/**', 'src/features/sales/**', 'src/features/quotes/**', 'src/features/recurring-invoices/**',
  'src/features/customers/**', 'src/features/suppliers/**', 'src/features/products/**', 'src/features/data-import/**', 'src/shared/lib/xlsx/zip.ts',
  'src/features/purchases/**', 'src/features/receivables/**', 'src/features/payables/**', 'src/features/shared-ledger/**',
  'src/features/movements/**', 'src/features/reconciliation/**', 'src/features/dashboard/**', 'src/features/reports/**',
  'src/features/company-settings/**', 'src/features/companies/**', 'src/features/onboarding/**', 'src/features/invitations/**',
  'src/features/fiscal-sequences/**', 'src/features/team/**', 'src/features/subscription/**', 'src/features/platform/**',
  'src/features/clients/**', 'src/features/assistant/**', 'src/features/access/**', 'src/features/warehouses/**',
  'src/features/money-accounts/**', 'src/features/cash-session/**', 'src/pages/**', 'src/app/SessionGate.tsx', 'src/app/useApplyLanguage.ts', 'src/shared/types/**',
  'src/shared/api/**', 'src/shared/components/**', 'src/shared/forms/**', 'src/shared/hooks/**', 'src/shared/ui/**',
  'src/layouts/**',
]

export default defineConfig([
  globalIgnores(['dist', 'test-dist', 'playwright-report', 'test-results', 'public/mockServiceWorker.js', 'src/shared/api/schema.d.ts']),
  {
    files: ['**/*.{ts,tsx}'],
    extends: [
      js.configs.recommended,
      tseslint.configs.recommended,
      reactHooks.configs.flat.recommended,
      reactRefresh.configs.vite,
    ],
    languageOptions: {
      globals: globals.browser,
    },
  },
  {
    // The tests may mount the whole application.
    files: ['src/**/*.{ts,tsx}'],
    ignores: ['**/*.test.{ts,tsx}', 'src/features/*/support/**'],
    plugins: { sanigest: { rules: { 'module-boundaries': moduleBoundaries } } },
    rules: { 'sanigest/module-boundaries': 'error' },
  },
  {
    files: TRANSLATED,
    ignores: ['**/*.test.{ts,tsx}', 'src/features/*/support/**', ...SPANISH],
    rules: {
      'no-restricted-syntax': ['error',
        { selector: 'JSXText[value=/^(?!\\s*(?:SaniGest|SANISA|ITBIS)\\s*$)[\\s\\S]*[A-Za-zÀ-ÿ]{3}/]', message: USE_T },
        { selector: `JSXAttribute[name.name=/^(${TEXT_PROPS})$/] > Literal[value=/^(?!(?:SaniGest|ITBIS|SKU)$).*[A-Za-zÀ-ÿ]{3}/]`, message: USE_T },
        { selector: `JSXAttribute[name.name=/^(${TEXT_PROPS})$/] TemplateElement[value.raw=/[A-Za-zÀ-ÿ]{3}/]`, message: USE_T },
        { selector: `Property[key.name=/^(${TEXT_PROPS}|header)$/] > Literal[value=/^(?!(?:ITBIS|(?:e-)?NCF|SKU|DGII)$).*[A-Za-zÀ-ÿ]{3}/]`, message: USE_T },
        { selector: 'Literal[value=/[áéíóúñ¿¡]|[a-z]{2} [a-z]{2}/]', message: USE_T },
        { selector: 'TemplateElement[value.raw=/[áéíóúñ¿¡]|[a-z]{2} [a-z]{2}/]', message: USE_T },
      ],
    },
  },
])
