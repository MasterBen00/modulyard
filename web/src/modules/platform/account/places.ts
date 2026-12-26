import { computed, ref, watch } from 'vue'
import app from '../../../app.json'

const names = (type: 'region' | 'currency') => new Intl.DisplayNames('en', { type })
const codes = 'AD AE AF AG AL AM AO AR AT AU AZ BA BB BD BE BF BG BH BI BJ BN BO BR BS BT BW BY BZ CA CD CF CG CH CI CL CM CN CO CR CU CV CY CZ DE DJ DK DM DO DZ EC EE EG ER ES ET FI FJ FM FR GA GB GD GE GH GM GN GQ GR GT GW GY HK HN HR HT HU ID IE IL IN IQ IR IS IT JM JO JP KE KG KH KI KM KN KP KR KW KZ LA LB LC LI LK LR LS LT LU LV LY MA MC MD ME MG MH MK ML MM MN MR MT MU MV MW MX MY MZ NA NE NG NI NL NO NP NR NZ OM PA PE PG PH PK PL PS PT PW PY QA RO RS RU RW SA SB SC SD SE SG SI SK SL SM SN SO SR SS ST SV SY SZ TD TG TH TJ TL TM TN TO TR TT TV TW TZ UA UG US UY UZ VC VE VN VU WS YE ZA ZM ZW'
export const countries = codes.split(' ').map((code) => ({ code, name: names('region').of(code)! })).sort((a, b) => a.name.localeCompare(b.name))
export const currencies = Intl.supportedValuesOf('currency').map((code) => ({ code, name: `${code}, ${names('currency').of(code)}` }))
export const timeZones = Intl.supportedValuesOf('timeZone')

/** Some browsers still use an older name that the list leaves out. */
export const localTimeZone = Intl.DateTimeFormat().resolvedOptions().timeZone
if (!timeZones.includes(localTimeZone)) timeZones.unshift(localTimeZone)

const usual: Record<string, string> = { BD: 'BDT', IN: 'INR', PK: 'PKR', LK: 'LKR', NP: 'NPR', GB: 'GBP', US: 'USD', CA: 'CAD', AU: 'AUD', AE: 'AED', SA: 'SAR', SG: 'SGD', MY: 'MYR', JP: 'JPY', CN: 'CNY', NO: 'NOK', SE: 'SEK', DK: 'DKK', DE: 'EUR', FR: 'EUR', IT: 'EUR', ES: 'EUR', NL: 'EUR', IE: 'EUR', BE: 'EUR', AT: 'EUR', PT: 'EUR', FI: 'EUR' }

/** Choosing a country also fills in its usual currency. */
export function useCountry() {
  const countryCode = ref((app as { country?: string }).country ?? 'BD')
  const currencyCode = ref(usual[countryCode.value] ?? 'USD')
  watch(countryCode, (code) => { if (usual[code]) currencyCode.value = usual[code] })
  return { countryCode, currencyCode, both: computed(() => ({ countryCode: countryCode.value, currencyCode: currencyCode.value })) }
}
