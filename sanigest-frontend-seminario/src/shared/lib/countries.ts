import { language } from '@/shared/i18n'
import type { SelectOption } from '@/shared/ui'

/** Códigos ISO 3166-1 alfa-2 de países y territorios. Los nombres salen de `Intl.DisplayNames` en español. */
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

/** Nombre que se guarda, siempre en español → nombre en el idioma de la pantalla. */
const SHOWN = new Map(REGION_CODES.map((code) => [names.of(code) ?? code, shownNames.of(code) ?? code]))

/** El nombre de un país guardado, en el idioma de la pantalla; tal cual si se escribió a mano. */
export const countryLabel = (saved: string) => SHOWN.get(saved) ?? saved

/** Nombres de países en español (lo que se guarda), ordenados como se ven, con República Dominicana primero. */
export const COUNTRY_NAMES: readonly string[] = [
  DEFAULT_COUNTRY,
  ...[...SHOWN.keys()].filter((n) => n !== DEFAULT_COUNTRY).sort((a, b) => collator.compare(countryLabel(a), countryLabel(b))),
]

/** Lo que se guarda para un país escrito en el idioma de la pantalla: `"Dominican Republic"` → `"República Dominicana"`. */
export const savedCountry = (text: string) =>
  COUNTRY_NAMES.find((name) => collator.compare(countryLabel(name), text) === 0 || collator.compare(name, text) === 0) ?? text

/**
 * Opciones del selector de país. El contrato guarda el nombre como texto: un valor ya guardado que no está en la
 * lista (escrito a mano antes del selector) se ofrece también, para no perderlo al editar.
 */
export function countryOptions(current: string | null | undefined, emptyLabel?: string): SelectOption[] {
  const options: SelectOption[] = emptyLabel === undefined ? [] : [{ value: '', label: emptyLabel }]
  const saved = current?.trim()
  if (saved && !COUNTRY_NAMES.includes(saved)) options.push({ value: saved, label: saved })
  return [...options, ...COUNTRY_NAMES.map((name) => ({ value: name, label: countryLabel(name) }))]
}
