import type { components } from './schema'

/**
 * The gateway's response bodies, by their name in its OpenAPI document. `schema.d.ts` is generated: after changing a response
 * in the gateway, regenerate `openapi.json` (see `OpenApiDocumentTest`) and run `npm run api:types`.
 */
export type Schemas = components['schemas']
