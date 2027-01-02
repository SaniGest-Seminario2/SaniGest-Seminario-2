import type { ProductAttribute } from '@/types/products'

/** Limits of `VariantPolicy`. */
export const ATTRIBUTES_MAX = 3
export const ATTRIBUTE_TEXT_MAX = 50
export const VARIANTS_MAX = 100
/** More combinations than these are not listed: nobody can choose among them. */
export const COMBINATIONS_MAX = 300

/** "Rojo" and "rojo" are the same value, like for the server. */
export const foldText = (text: string) => text.trim().normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase()

/** What is typed (`S, M, L`) → its values, each one once. `known`: the ones the attribute already had. */
export function splitValues(text: string, known: readonly string[] = []): string[] {
  const seen = new Set(known.map(foldText))
  return text.split(',').map((value) => value.trim()).filter((value) => {
    if (value === '' || seen.has(foldText(value))) return false
    seen.add(foldText(value))
    return true
  })
}

export const countCombinations = (attributes: readonly ProductAttribute[]) =>
  attributes.reduce((total, { values }) => total * values.length, attributes.length === 0 ? 0 : 1)

/** Every combination of one value of each attribute: the last one changes first. */
export const combine = (attributes: readonly ProductAttribute[]): string[][] => attributes.length === 0 ? [] :
  attributes.reduce<string[][]>((rows, { values }) => rows.flatMap((row) => values.map((value) => [...row, value])), [[]])

/** `M / Rojo`, like in the name of the variant. */
export const describeValues = (values: readonly string[]) => values.join(' / ')
/** Tells combinations apart whatever their values have inside. */
export const combinationKey = (values: readonly string[]) => JSON.stringify(values)
/** The values of a variant that already exists. */
export const valuesOf = ({ attributes }: { attributes: readonly ProductAttribute[] }) => attributes.map(({ values }) => values[0])
