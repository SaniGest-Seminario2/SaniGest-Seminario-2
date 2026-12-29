/** Las mismas claves que el español, con cualquier texto. */
export type Translation<T> = { readonly [K in keyof T]: string }
