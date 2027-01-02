import type { MovementCategory, MovementTaxType } from '@/types/movements'
import type { Schemas } from '@/types/api'
import { translator, type Translator } from '@/shared/i18n'

const t = translator('movements')

export const categoryLabel = (category: MovementCategory, text: Translator<'movements'> = t): string => text(`category_${category}`)

export const taxTypeLabel = (taxType: MovementTaxType, text: Translator<'movements'> = t): string => text(`taxType_${taxType}`)

/** What the movement is for: what a person wrote, or the system's sentence with the number of the invoice or purchase. */
export const conceptLabel = (
  { concept, conceptCode, sourceNumber }: Pick<Schemas['MovementBody'], 'concept' | 'conceptCode' | 'sourceNumber'>,
  text: Translator<'movements'> = t,
): string => (conceptCode ? text(`concept_${conceptCode}`, { number: sourceNumber ?? '' }) : concept ?? '')
