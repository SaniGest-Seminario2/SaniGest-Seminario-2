import { dirname, relative, resolve } from 'node:path'

/**
 * Folders of src/, from the one that knows nothing about the rest to the one that assembles them all: each one only imports
 * from its own line and the ones above. A longer path wins over a shorter one.
 */
const LAYERS = [
  ['shared'],
  ['types'],
  ['errors'],
  ['store/slices'],
  ['apis/client'],
  ['constants', 'schemas', 'services'],
  ['apis'],
  ['contexts'],
  ['hooks'],
  ['components'],
  ['pages'],
  ['layouts'],
  ['store'],
  ['routers'],
]

/**
 * Modules of the application, from the most basic to the ones that use the most. Inside `types`, `services`, `apis`, `hooks`…
 * each one may only import from those before it, so two modules never depend on each other. What two of them need goes in an
 * earlier one, and a screen that joins several is a page.
 */
export const MODULES = [
  // Who the user is, what they may do and how their company is set up.
  'company', 'auth', 'access', 'data-import', 'session', 'subscription', 'company-settings', 'team',
  // Who is traded with and what is traded.
  'customers', 'suppliers', 'warehouses', 'products', 'inventory',
  // Where the money is and how a document is paid.
  'money-accounts', 'shared-ledger', 'cash-session',
  // Documents and their payments.
  'invoices', 'quotes', 'recurring-invoices', 'sales', 'receivables', 'purchases', 'payables', 'cash', 'pos', 'fiscal-sequences',
  // What is read from them.
  'movements', 'reconciliation', 'dashboard', 'reports', 'audit', 'clients', 'assistant',
  // Before entering a company, and outside of any.
  'invitations', 'onboarding', 'companies', 'profile', 'platform',
]

/** Folders with one subfolder or one file (`types/moneyAccounts.ts`) for each module. */
const BY_MODULE = ['types', 'constants', 'schemas', 'services', 'apis', 'contexts', 'hooks', 'components']
/** Their subfolders that belong to no module. */
const COMMON = ['common', 'ui', 'client']
/** Files with a name of their own. */
const OWNERS = { receptions: 'purchases', receivedInvoices: 'purchases', variants: 'products', priceLists: 'products' }

/** Only for the tests and for the simulated backend that main.tsx starts in development. */
const SUPPORT = ['mocks', 'test']

const RULE_FILE = 'eslint-rules/moduleBoundaries.js'

const inside = (path, folder) => path === folder || path.startsWith(`${folder}/`)

function layerOf(path) {
  const folder = LAYERS.flat().filter((name) => inside(path, name)).sort((a, b) => b.length - a.length)[0]
  return { folder, level: LAYERS.findIndex((names) => names.includes(folder)) }
}

/** The module of a file and whether the name is a known one; null if it belongs to none. */
function moduleOf(path) {
  const [folder, name, ...rest] = path.split('/')
  if (!BY_MODULE.includes(folder) || COMMON.includes(name)) return null
  const file = name.replace(/\..*$/, '')
  const id = Object.hasOwn(OWNERS, file) ? OWNERS[file] : file.replace(/[A-Z]/g, (letter) => `-${letter.toLowerCase()}`)
  // A loose file with another name (`types/documents.ts`) is common to all; a folder has to be of a module.
  return MODULES.includes(id) || rest.length > 0 ? id : null
}

function modulesViolation(from, to) {
  const [module, target] = [moduleOf(from), moduleOf(to)]
  for (const name of [module, target]) {
    if (name && !MODULES.includes(name)) return `The module "${name}" is missing from MODULES, in ${RULE_FILE}.`
  }
  if (!target || module === target) return null
  if (!module) return BY_MODULE.includes(from.split('/')[0]) ? `"${from}" is common to every module and cannot depend on "${target}".` : null
  return MODULES.indexOf(target) > MODULES.indexOf(module)
    ? `The module "${module}" comes before "${target}" and cannot depend on it: see MODULES, in ${RULE_FILE}.`
    : null
}

/** Why a file cannot import another one, both relative to src/ and with `/`, or null if it can. */
export function violation(from, to) {
  const [source, target] = [layerOf(from), layerOf(to)]
  if (!from.includes('/') || SUPPORT.some((folder) => inside(from, folder))) return null
  if (SUPPORT.some((folder) => inside(to, folder))) return `"${to}" is only for tests and development.`
  if (source.level < 0) return `"${from}" is in a folder that is missing from LAYERS, in ${RULE_FILE}.`
  if (target.level > source.level) return `"${source.folder}" cannot import from "${target.folder}": see LAYERS, in ${RULE_FILE}.`
  if (source.folder === 'pages' && target.folder === 'pages' && from.split('/')[1] !== to.split('/')[1]) {
    return 'A page cannot import from another module\'s pages: what they share is a component, a hook or a service.'
  }
  return modulesViolation(from, to)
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
