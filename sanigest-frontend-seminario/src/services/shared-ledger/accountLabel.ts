import { translator, type Translator } from '@/shared/i18n'
import type { MoneyAccountRef } from '@/types/moneyAccounts'

const t = translator('movements')

/** The account's name: the one the company wrote or, in an initial one it has not named, the system's. */
export const accountLabel = ({ name, nameCode }: Pick<MoneyAccountRef, 'name' | 'nameCode'>, text: Translator<'movements'> = t): string =>
  (nameCode ? text(`accountName_${nameCode}`) : name ?? '')
