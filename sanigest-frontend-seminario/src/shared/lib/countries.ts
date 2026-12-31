import { language } from '@/shared/i18n'
import type { SelectOption } from '@/shared/ui'

/** ISO 3166-1 alpha-2 codes of countries and territories. The names come from `Intl.DisplayNames` in Spanish. */
const REGION_CODES = (
  'AD AE AF AG AI AL AM AO AR AS AT AU AW AX AZ BA BB BD BE BF BG BH BI BJ BL BM BN BO BQ BR BS BT BW BY BZ CA CC CD CF '
  + 'CG CH CI CK CL CM CN CO CR CU CV CW CX CY CZ DE DJ DK DM DO DZ EC EE EG EH ER ES ET FI FJ FK FM FO FR GA GB GD GE '
  + 'GF GG GH GI GL GM GN GP GQ GR GT GU GW GY HK HN HR HT HU ID IE IL IM IN IQ IR IS IT JE JM JO JP KE KG KH KI KM KN '
  + 'KP KR KW KY KZ LA LB LC LI LK LR LS LT LU LV LY MA MC MD ME MF MG MH MK ML MM MN MO MP MQ MR MS MT MU MV MW MX MY '
  + 'MZ NA NC NE NF NG NI NL NO NP NR NU NZ OM PA PE PF PG PH PK PL PM PN PR PS PT PW PY QA RE RO RS RU RW SA SB SC SD '
  + 'SE SG SH SI SK SL SM SN SO SR SS ST SV SX SY SZ TC TD TG TH TJ TK TL TM TN TO TR TT TV TW TZ UA UG US UY UZ VA VC '
  + 'VE VG VI VN VU WF WS YE YT ZA ZM ZW'
).split(' ')

export const DEFAULT_COUNTRY = 'República Dominicana'

const names = new Intl.DisplayNames(['es'], { type: 'region' })
const shownNames = new Intl.DisplayNames([language], { type: 'region' })
const collator = new Intl.Collator(language)

/** Name that is stored, always in Spanish → name in the screen's language. */
const SHOWN = new Map(REGION_CODES.map((code) => [names.of(code) ?? code, shownNames.of(code) ?? code]))

/** Name of an ISO code, in the screen's language: `"DO"` → `"República Dominicana"`. */
export const countryName = (code: string) => shownNames.of(code) ?? code

/** The name of a stored country, in the screen's language; as is if it was typed by hand. */
export const countryLabel = (saved: string) => SHOWN.get(saved) ?? saved

/** Country names in Spanish (what is stored), sorted as they are seen, with the Dominican Republic first. */
export const COUNTRY_NAMES: readonly string[] = [
  DEFAULT_COUNTRY,
  ...[...SHOWN.keys()].filter((n) => n !== DEFAULT_COUNTRY).sort((a, b) => collator.compare(countryLabel(a), countryLabel(b))),
]

/** What is stored for a country written in the screen's language: `"Dominican Republic"` → `"República Dominicana"`. */
export const savedCountry = (text: string) =>
  COUNTRY_NAMES.find((name) => collator.compare(countryLabel(name), text) === 0 || collator.compare(name, text) === 0) ?? text

/**
 * Options of the country selector. The contract stores the name as text: an already stored value that is not in
 * the list (typed by hand before the selector) is offered too, so as not to lose it when editing.
 */
export function countryOptions(current: string | null | undefined, emptyLabel?: string): SelectOption[] {
  const options: SelectOption[] = emptyLabel === undefined ? [] : [{ value: '', label: emptyLabel }]
  const saved = current?.trim()
  if (saved && !COUNTRY_NAMES.includes(saved)) options.push({ value: saved, label: saved })
  return [...options, ...COUNTRY_NAMES.map((name) => ({ value: name, label: countryLabel(name) }))]
}
