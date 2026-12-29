import js from '@eslint/js'
import globals from 'globals'
import reactHooks from 'eslint-plugin-react-hooks'
import reactRefresh from 'eslint-plugin-react-refresh'
import tseslint from 'typescript-eslint'
import { defineConfig, globalIgnores } from 'eslint/config'

const USE_T = 'Texto visible sin traducir: va en src/shared/i18n (docs/i18n.md).'
const TEXT_PROPS = 'label|title|description|placeholder|hint|caption|aria-label|aria-valuetext|loadingText|confirmLabel|cancelLabel|emptyText|noResultsText|actionsHeader|subtitle|message|noun'

/** Lo ya traducido. Cada módulo se añade aquí en el mismo PR que lo traduce. */
const TRANSLATED = [
  'src/features/cash/**', 'src/features/profile/**', 'src/features/session/**', 'src/features/shared-ledger/AccountField.tsx',
  'src/shared/api/**', 'src/shared/components/**', 'src/shared/forms/**', 'src/shared/hooks/**', 'src/shared/ui/**',
  'src/layouts/**', 'src/pages/**',
]

export default defineConfig([
  globalIgnores(['dist', 'public/mockServiceWorker.js']),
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
    files: TRANSLATED,
    ignores: ['**/*.test.{ts,tsx}'],
    rules: {
      'no-restricted-syntax': ['error',
        { selector: 'JSXText[value=/^(?!\\s*(?:SaniGest|SANISA)\\s*$)[\\s\\S]*[A-Za-zÀ-ÿ]{3}/]', message: USE_T },
        { selector: `JSXAttribute[name.name=/^(${TEXT_PROPS})$/] > Literal[value=/^(?!SaniGest$).*[A-Za-zÀ-ÿ]{3}/]`, message: USE_T },
        { selector: `JSXAttribute[name.name=/^(${TEXT_PROPS})$/] TemplateElement[value.raw=/[A-Za-zÀ-ÿ]{3}/]`, message: USE_T },
        { selector: `Property[key.name=/^(${TEXT_PROPS}|header)$/] > Literal[value=/[A-Za-zÀ-ÿ]{3}/]`, message: USE_T },
        { selector: 'Literal[value=/[áéíóúñ¿¡]|[a-z]{2} [a-z]{2}/]', message: USE_T },
        { selector: 'TemplateElement[value.raw=/[áéíóúñ¿¡]|[a-z]{2} [a-z]{2}/]', message: USE_T },
      ],
    },
  },
])
