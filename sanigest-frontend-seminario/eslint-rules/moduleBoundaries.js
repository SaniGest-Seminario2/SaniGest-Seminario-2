import { dirname, relative, resolve } from 'node:path'

/** Layers of src/, from the one that knows nothing about the rest to the one that assembles them all. */
const LAYERS = ['shared', 'features', 'pages', 'layouts', 'app']

/**
 * Folders of src/features/, from the most basic to the ones that use the most: each one may only import from those before
 * it, so two features never depend on each other. What two of them need goes in an earlier one or in shared/, and a screen
 * that joins several goes in pages/.
 */
export const FEATURES = [
  // Who the user is, what they may do and how their company is set up.
  'company', 'auth', 'access', 'data-import', 'session', 'subscription', 'company-settings', 'team',
  // Who is traded with and what is traded.
  'customers', 'suppliers', 'warehouses', 'products', 'inventory',
  // Where the money is and how a document is paid.
  'money-accounts', 'shared-ledger', 'cash-session',
  // Documents and their payments.
  'invoices', 'quotes', 'recurring-invoices', 'sales', 'receivables', 'purchases', 'payables', 'cash', 'pos', 'fiscal-sequences',
  // What is read from them.
  'movements', 'reconciliation', 'dashboard', 'reports', 'clients', 'assistant',
  // Before entering a company, and outside of any.
  'invitations', 'onboarding', 'companies', 'profile', 'platform',
]

/** Only for the tests and for the simulated backend that main.tsx starts in development. */
const SUPPORT = ['mocks', 'test']

/** Why a file cannot import another one, both relative to src/ and with `/`, or null if it can. */
export function violation(from, to) {
  const [layer, feature] = from.split('/')
  const [targetLayer, targetFeature] = to.split('/')
  if (!LAYERS.includes(layer)) return null
  if (SUPPORT.includes(targetLayer)) return `"${layer}" cannot use "${targetLayer}": it is only for tests and development.`
  if (LAYERS.indexOf(targetLayer) > LAYERS.indexOf(layer)) {
    return `"${layer}" cannot import from "${targetLayer}": the dependencies go ${[...LAYERS].reverse().join(' → ')}.`
  }
  if (layer === 'features' && targetLayer === 'features' && targetFeature !== feature) {
    const [position, targetPosition] = [feature, targetFeature].map((name) => FEATURES.indexOf(name))
    if (position < 0) return `"features/${feature}" is missing from FEATURES, in eslint-rules/moduleBoundaries.js.`
    if (targetPosition < 0) return `"features/${targetFeature}" is missing from FEATURES, in eslint-rules/moduleBoundaries.js.`
    if (targetPosition > position) {
      return `"features/${feature}" comes before "features/${targetFeature}" and cannot depend on it: see FEATURES, in eslint-rules/moduleBoundaries.js.`
    }
  }
  return null
}

/** Keeps the dependencies between the folders of src/ in a single direction, also with relative paths and `import()`. */
export const moduleBoundaries = {
  meta: { type: 'problem', schema: [], messages: { forbidden: '{{reason}}' } },
  create(context) {
    const src = resolve(context.cwd, 'src')
    const inSrc = (path) => relative(src, path).replaceAll('\\', '/')
    const from = inSrc(context.filename)

    function check(source) {
      if (typeof source?.value !== 'string') return
      const target = source.value
      let to
      if (target.startsWith('@/')) to = target.slice(2)
      else if (target.startsWith('.')) to = inSrc(resolve(dirname(context.filename), target))
      else return
      const reason = violation(from, to)
      if (reason) context.report({ node: source, messageId: 'forbidden', data: { reason } })
    }

    return {
      ImportDeclaration: (node) => check(node.source),
      ImportExpression: (node) => check(node.source),
      ExportNamedDeclaration: (node) => check(node.source),
      ExportAllDeclaration: (node) => check(node.source),
      // import('…').Type in a type position.
      TSImportType: (node) => check(node.source ?? node.argument?.literal),
    }
  },
}
