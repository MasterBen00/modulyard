/** What the server sends. Money and weights are text, so nothing is rounded on the way. */
export interface Stop {
  id: string; job: string; number: string; kind: 'DELIVER' | 'COLLECT' | 'TRANSFER'; recipient: string; address: string; position: number; state: 'OPEN' | 'ARRIVED' | 'DONE' | 'FAILED'; window: string; date: string
  parcels: number; weight: string | null; cashDue: string; lat: number | null; lng: number | null; near: boolean; eta: string; km: string; arrivedAt: string | null; finishedAt: string | null; addedLate: boolean; warnings: string[]
}
export interface Route {
  id: string; version: number; number: string; date: string; driver: string; driverName: string; vehicle: string | null; state: 'PLANNED' | 'RUNNING' | 'DONE'; startTime: string; acceptedAt: string | null; startedAt: string | null
  start: string; end: string; km: string; kg: string; parcels: number; road: boolean; warnings: string[]; stops: Stop[]
}
/** What the drivers of a day can do. */
export interface Room { drivers: number; jobs: number; most: number; kg: string; mostKg: string | null }
export interface Waiting {
  id: string; number: string; kind: Stop['kind']; state: 'NEW' | 'FAILED'; recipient: string; address: string; area: string | null; areaName: string | null; window: string; date: string; parcels: number; weight: string | null; cashDue: string
  lat: number | null; lng: number | null; near: boolean; failedBecause: string | null; advice: 'RETRY' | 'RETURN' | null; holder: string | null; late: boolean
}
export interface Place { name: string; lat: number | null; lng: number | null }
export interface Board {
  today: string; date: string; depot: Place; speed: number; room: Room | null; waiting: Waiting[]; routes: Route[]; drivers: { id: string; name: string; vehicle: string | null; hours: string | null }[]
  here: { route: string; lat: number; lng: number; at: string }[]; areas: { id: string; name: string; jobs: number; capacity: number | null }[]
}
export interface Suggestion { driver: string; name: string; score: number; why: string[] }

export type Proof = 'NONE' | 'ANY' | 'PHOTO' | 'SIGNATURE' | 'CODE' | 'BARCODE'
export interface DriveStop { stop: Stop; phone: string | null; goods: string | null; instructions: string | null; proof: Proof; codeCheck: string; barcodes: string[]; cashCollected: string; failedBecause: string | null }
export interface DriveRoute { id: string; number: string; date: string; state: Route['state']; startTime: string; vehicle: string | null; acceptedAt: string | null; startedAt: string | null; end: string; km: string; warnings: string[]; stops: DriveStop[]; checkPoints: string[]; checked: boolean; cold?: boolean }
export interface Purse { driver: string; name: string; collected: string; handedOver: string; held: string; since: string | null }
export interface CashEntry { id: string; kind: 'COLLECTED' | 'HANDED_OVER'; amount: string; job: string | null; jobNumber: string | null; handover: string | null; handoverNumber: string | null; why: string | null; at: string }
export interface Drive {
  me: { id: string; name: string; shareLocation: boolean } | null; today: string; company: string; currency: string; routes: DriveRoute[]; reasons: { id: string; name: string }[]; purse: Purse | null; cash: CashEntry[]; locationDays: number
}
export interface Act {
  key: string; kind: 'ACCEPT' | 'CHECK' | 'TEMPERATURE' | 'START' | 'ARRIVE' | 'DONE' | 'FAILED' | 'END'; at: string; routeId?: string; celsius?: string; stopId?: string; reasonId?: string; note?: string | null; receivedBy?: string | null; cash?: string | null; code?: string | null
  barcodes?: string[]; photos?: string[]; signature?: string | null; lat?: string; lng?: string; wrong?: string[]
}
/** Something the driver did that the server does not know yet. A problem means the server said no. */
export interface Unsent { at?: number; title: string; problem: string | null; act: Act }
export interface BagView { id: string; number: string; state: 'OPEN' | 'CLOSED' | 'ON_WAY' | 'HERE' | 'EMPTY' | 'LOST'; from: string; to: string; parcels: number; trip: string | null; late: boolean }
export interface Lying { code: string; job: string; number: string; recipient: string; area: string | null; toward: string | null; since: string }
