import type { components } from './schema'

/**
 * The gateway's response bodies, by their name in its OpenAPI document. `schema.d.ts` is generated: after changing a response
 * in the gateway, regenerate `openapi.json` (see `OpenApiDocumentTest`) and run `npm run api:types`.
 */
export type Schemas = components['schemas']

/** Envelope of all the gateway's responses. In errors, `data` is the detail (string) or `null`. */
export type ApiResponse<T> = {
  success: boolean
  message: string
  data: T
  /** In 400, 415 and 429 errors: the same as `data`, with the code of each message. */
  errors?: readonly ServerError[] | null
}

/** Page of results from the backend; `page` is 0-based. */
export type Page<T> = Omit<Schemas['PageBody.CustomerListItemBody'], 'items'> & { items: T[] }

/** Pagination parameters: `page` 0..10000, `size` 1..100 (the gateway rejects other values with 400). */
export type PageParams = {
  page?: number
  size?: number
}

/** A server error. Without a code, `message` is an internal text of the server: it is never shown. */
export type ServerError = {
  field: string | null
  code: string | null
  params: Readonly<Record<string, string>>
  message: string
}
