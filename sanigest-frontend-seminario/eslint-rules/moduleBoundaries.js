import { dirname, relative, resolve } from 'node:path'

/** Layers of src/, from the one that knows nothing about the rest to the one that assembles them all. */
const LAYERS = ['shared', 'features', 'layouts', 'app']

/** Features the rest rely on: each one may only use the ones listed. The others have no restriction between them. */
const FOUNDATION = {
  company: [],
  auth: ['company'],
  'data-import': [],
}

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
  const allowed = layer === 'features' && targetLayer === 'features' && Object.hasOwn(FOUNDATION, feature) && FOUNDATION[feature]
  if (allowed && targetFeature !== feature && !allowed.includes(targetFeature)) {
    return `"features/${feature}" is a base of the other features and cannot depend on "features/${targetFeature}".`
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
