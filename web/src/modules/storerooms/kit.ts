export type Amount = string | number
export interface Named { id: string; name: string }
export interface Room { id: string; floor: string; name: string; kind: string; size: string; area: Amount; price: Amount; deposit: Amount; features: string[]; row: number; column: number; state: string; contract: string | null; number: string | null; customer: string | null; until: string | null; from: string | null }
export interface Plan { houses: (Named & { address: string | null; online: boolean })[]; house: string | null; day: string; floors: Named[]; rooms: Room[] }
export interface Goods { id: string; number: string; description: string; quantity: number; remaining: number; asked: number; place: string; receivedOn: string; monthly: Amount; movement: Amount }
export interface Order { id: string; number: string; goods: string; goodsNumber: string; quantity: number; kind: string; state: string; askedOn: string; doneOn: string | null; certificate: string | null; note: string | null; place: string; customer: string }
export interface Change { from: string; price: Amount; toldOn: string }
export interface Info {
  state: string; today: string; blocked: boolean; stays: { room: string; name: string; from: string; until: string | null; price: Amount }[]; changes: Change[]; passes: { person: string; name: string | null; code: string }[]
  steps: { step: string; on: string; proof: string | null; invoice: string }[]; visits: Visit[]; goods: Goods[]; orders: Order[]; deposits: { kind: string; amount: Amount; on: string }[]; accounts: Named[]
  deposit: Amount; held: Amount; noticeFrom: string; riseFrom: string; page: string | null; secondName: string | null; secondEmail: string | null; canDesk: boolean; canMoney: boolean; canDebt: boolean; canStore: boolean
}
export interface Visit { at: string; who: string; allowed: boolean; contract: string | null }
export interface Late { contract: string; number: string; customer: string; phone: string | null; invoice: string; due: string; days: number; open: Amount; step: string | null }
export interface Desk {
  today: string; rooms: number; taken: number; late: Late[]; moves: { id: string; number: string; customer: string; room: string; on: string; arrives: boolean }[]; orders: Order[]
  tasks: { id: string; name: string; room: string; dueOn: string; note: string | null }[]; waiting: { id: string; name: string; house: string; size: string; email: string; phone: string | null; offered: boolean }[]; canMoney: boolean
}

export const SIZES: Record<string, string> = { SMALL: 'Small', MEDIUM: 'Medium', LARGE: 'Large' }
export const KINDS: Record<string, string> = { ROOM: 'Room', CONTAINER: 'Container', BOAT: 'Boat space', CARAVAN: 'Caravan space', ARCHIVE: 'Archive' }
export const ROOMS: Record<string, string> = { FREE: 'Free', COMING: 'Free, rented later', HELD: 'Reserved', TAKEN: 'Rented', LEAVING: 'Leaves soon', LATE: 'Access blocked', OUT: 'Out of use' }
export const LOOKS: Record<string, string> = {
  FREE: 'border-(--ui-success) bg-success/15', COMING: 'border-(--ui-success) border-dashed bg-success/5', HELD: 'border-(--ui-warning) border-dashed bg-warning/10',
  TAKEN: 'border-brand bg-brand/10', LEAVING: 'border-(--ui-warning) bg-warning/15', LATE: 'border-(--ui-error) bg-error/10', OUT: 'border-line bg-canvas text-quiet',
}
export const STEPS: Record<string, string> = { REMINDER: 'Reminded', BLOCK: 'Access blocked', WARNING: 'Last warning', LIEN: 'Goods kept as security', CLEAR: 'Room may be cleared' }
export const COVERS: Record<string, string> = { NONE: 'No cover from us', BASIC: 'Basic cover', EXTENDED: 'Extended cover' }
export const ORDERS: Record<string, string> = { RETURN: 'Bring back', DESTROY: 'Destroy' }
export const ORDER_STATES: Record<string, string> = { ASKED: 'Asked', DONE: 'Done', CANCELLED: 'Cancelled' }
export const DEPOSITS: Record<string, string> = { TAKEN: 'Deposit taken', USED: 'Used for bills', BACK: 'Given back' }

export const many = (n: number, one: string, more = `${one}s`) => `${n} ${n === 1 ? one : more}`
/** As somebody typed it, with a point or a comma. Null when nothing is there. What is no number goes to the server as it is, which says so. */
export const amount = (typed: string | null | undefined) => String(typed ?? '').trim().replace(',', '.') || null
/** A code of eight digits is easier to type in two parts. */
export const spaced = (code: string) => code.replace(/^(\d{4})(\d{4})$/, '$1 $2')
/** Days for pages where nobody signs in. */
export const day = (d: string) => new Intl.DateTimeFormat('en-GB', { timeZone: 'UTC', day: 'numeric', month: 'long', year: 'numeric' }).format(new Date(`${d}T00:00:00Z`))
/** What the first month costs when it begins on this day. The server decides in the same way. */
export function firstMonth(price: Amount, from: string, decimals = 2): number {
  const [y, m, d] = from.split('-').map(Number) as [number, number, number]
  const all = new Date(Date.UTC(y, m, 0)).getUTCDate()
  const unit = 10 ** decimals
  return Math.round(((Number(price) * (all - d + 1)) / all) * unit + 1e-9) / unit
}
/** The rooms of a floor in the order of the plan, and how wide the plan is. */
export const across = (rooms: { column: number }[]) => Math.max(1, ...rooms.map((r) => r.column))
