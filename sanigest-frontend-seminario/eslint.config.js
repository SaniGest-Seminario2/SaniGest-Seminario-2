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
const SPANISH = ['src/components/invoices/PrintedReceipt.tsx', 'src/services/invoices/printedTexts.ts', 'src/services/invoices/electronicMessage.ts',
  'src/services/pos/walkInCustomer.ts',
  'src/services/reports/officialTexts.ts', 'src/services/reports/it1.ts']

/** Where there may be visible text. */
const TRANSLATED = ['apis', 'components', 'constants', 'contexts', 'errors', 'hooks', 'layouts', 'pages', 'routers', 'schemas', 'services', 'types']
  .map((folder) => `src/${folder}/**`).concat('src/shared/forms/**', 'src/shared/lib/xlsx/zip.ts')

export default defineConfig([
  globalIgnores(['dist', 'test-dist', 'playwright-report', 'test-results', 'public/mockServiceWorker.js', 'src/types/schema.d.ts']),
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
    ignores: ['**/*.test.{ts,tsx}'],
    plugins: { sanigest: { rules: { 'module-boundaries': moduleBoundaries } } },
    rules: { 'sanigest/module-boundaries': 'error' },
  },
  {
    files: TRANSLATED,
    ignores: ['**/*.test.{ts,tsx}', ...SPANISH],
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
