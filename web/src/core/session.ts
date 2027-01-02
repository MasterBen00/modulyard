import { computed, ref } from 'vue'
import { get, unreachable } from './api'
import { forgetRecents } from './recents'

export interface CompanySettings {
  name: string
  countryCode: string
  currencyCode: string
  timeZone: string
  numberFormat: 'standard' | 'south_asian'
  dateFormat: string
  financialYearMonth: number
  brandColor: string
  printDetails: string
  printFooter: string
  printLayout: 'classic' | 'bold' | 'compact'
  modulesOff: string[]
  setupDone: boolean
  hasLogo: boolean
  version: number
}

export interface Me {
  userId: string
  name: string
  email: string
  emailConfirmed: boolean
  twoStepOn: boolean
  companyId: string | null
  company: CompanySettings | null
  /** signIn: it opens only through the company's own sign-in service. */
  companies: { id: string; name: string; signIn: boolean }[]
  owner: boolean
  permissions: Record<string, string>
  modules: string[]
  /** Modules that this company turned off, or that its plan does not have. */
  off: string[]
  /** The real company, when this one is only a copy to try things in. */
  trialOf: { id: string; name: string } | null
  /** This person runs the server for many companies. */
  operator: boolean
  /** Everything can be read, and nothing changed. */
  held: boolean
  /** Signed in through the company's own service, so only this company is open and not the person's own account. */
  throughCompany: boolean
}

export const me = ref<Me | null>(null)
/** A public server where anybody tries the sample companies. */
export const demo = ref(false)
export const company = computed(() => me.value?.company ?? null)
/** Whether a module is not turned off. What was kept for working offline may be from before the server told this. */
export const uses = (module: string) => !me.value?.off?.includes(module)
/** The same rule as on the server: a part that is turned off is closed for everybody, also for owners. */
export const can = (permission: string) => !!me.value && (permission === 'operator' ? me.value.operator : uses(permission.split('.')[0]!) && (me.value.owner || permission in me.value.permissions))
/** Not only for the person's own records, or those of a team or branch. */
export const canAll = (permission: string) => can(permission) && (me.value!.owner || me.value!.permissions[permission] === 'ALL')

const KEPT = 'modulyard-offline'
interface Kept { paths: string[]; me: Me }
const kept = () => JSON.parse(localStorage.getItem(KEPT) ?? 'null') as Partial<Kept> | null
/** For screens that must also open without a connection, such as a till and the route of a driver. Forgotten when the person signs out. */
export function keepSession(path: string) {
  const before = kept()
  const same = before?.paths && before.me?.userId === me.value!.userId && before.me?.companyId === me.value!.companyId
  localStorage.setItem(KEPT, JSON.stringify({ paths: [...new Set([...(same ? before.paths! : []), path])], me: me.value } satisfies { paths: string[]; me: Me | null }))
}
export function forgetSession() {
  localStorage.removeItem(KEPT)
  forgetRecents()
}

export async function loadSession() {
  try {
    const start = await get<{ signedIn: boolean; demo?: boolean; me?: Me }>('/api/auth/start')
    me.value = start.me ?? null
    demo.value = !!start.demo
    // The sign-in page then offers the same way again.
    if (start.me?.throughCompany && start.me.company) localStorage.setItem('modulyard-sign-in-company', JSON.stringify({ id: start.me.companyId, name: start.me.company.name }))
  } catch (error) {
    const before = kept()
    if (!before?.me || !unreachable(error) || !before.paths?.some((path) => location.pathname.startsWith(path))) throw error
    me.value = before.me
  }
}
