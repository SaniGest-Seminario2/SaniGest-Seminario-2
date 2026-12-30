/** The same keys as the Spanish one, with any text. */
export type Translation<T> = { readonly [K in keyof T]: string }
