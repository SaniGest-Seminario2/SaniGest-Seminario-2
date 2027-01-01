import { language } from '@/shared/i18n'
import type { SelectOption } from './uiTypes'

/** ISO 3166-1 alpha-2 codes, which are what is stored. The names come from `Intl.DisplayNames` in the screen's language. */
const CODES = (
  'AD AE AF AG AI AL AM AO AQ AR AS AT AU AW AX AZ BA BB BD BE BF BG BH BI BJ BL BM BN BO BQ BR BS BT BV BW BY BZ CA '
  + 'CC CD CF CG CH CI CK CL CM CN CO CR CU CV CW CX CY CZ DE DJ DK DM DO DZ EC EE EG EH ER ES ET FI FJ FK FM FO FR GA '
  + 'GB GD GE GF GG GH GI GL GM GN GP GQ GR GS GT GU GW GY HK HM HN HR HT HU ID IE IL IM IN IO IQ IR IS IT JE JM JO JP '
  + 'KE KG KH KI KM KN KP KR KW KY KZ LA LB LC LI LK LR LS LT LU LV LY MA MC MD ME MF MG MH MK ML MM MN MO MP MQ MR MS '
  + 'MT MU MV MW MX MY MZ NA NC NE NF NG NI NL NO NP NR NU NZ OM PA PE PF PG PH PK PL PM PN PR PS PT PW PY QA RE RO RS '
  + 'RU RW SA SB SC SD SE SG SH SI SJ SK SL SM SN SO SR SS ST SV SX SY SZ TC TD TF TG TH TJ TK TL TM TN TO TR TT TV TW '
  + 'TZ UA UG UM US UY UZ VA VC VE VG VI VN VU WF WS YE YT ZA ZM ZW'
).split(' ')

export const DEFAULT_COUNTRY = 'DO'

const names = new Intl.DisplayNames([language], { type: 'region' })
const collator = new Intl.Collator(language)

/** Name of an ISO code, in the screen's language: `"DO"` → `"República Dominicana"`. */
export const countryName = (code: string) => names.of(code) ?? code

export const isCountry = (code: string) => CODES.includes(code)

/** Options of the country selector, sorted as they are seen, with the Dominican Republic first. */
export const COUNTRY_OPTIONS: readonly SelectOption[] = CODES
  .map((code) => ({ value: code, label: countryName(code) }))
  .sort((left, right) => Number(right.value === DEFAULT_COUNTRY) - Number(left.value === DEFAULT_COUNTRY) || collator.compare(left.label, right.label))

const sameText = new Intl.Collator(language, { sensitivity: 'base' })

const WRITTEN = ['es', 'en'].map((line) => new Intl.DisplayNames([line], { type: 'region' }))

/** Code of a country written by its name in Spanish or English, or by its code; the text as is if none matches. */
export function countryCode(text: string): string {
  return CODES.find((code) => sameText.compare(code, text) === 0 || WRITTEN.some((displayNames) => sameText.compare(displayNames.of(code) ?? code, text) === 0)) ?? text
}
