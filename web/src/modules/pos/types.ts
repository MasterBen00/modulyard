export interface Shift { id: string; name: string; tillId: string; cashierId: string; openedAt: string; device: string; next: number }
export interface Till { id: string; name: string; code: string; branch: string | null; shift: Shift | null; shop: Shop | null; reader?: boolean }
/** What head office decided for the shop of a till. Null or empty where it is like everywhere. */
export interface Assortment { id: string; name: string }
export interface Shop { priceList: string | null; maxDiscount: string | null; returnsByManagers: boolean | null; receiptNote: string | null; buttons: { itemId: string; name: string }[]; methods: string[]; assortment: Assortment | null }
export interface Cashier { id: string; name: string; manager: boolean; ready: boolean }
export interface Method { id: string; name: string; kind: 'CASH' | 'CARD' | 'WALLET' | 'ACCOUNT' | 'CREDIT' | 'GIFT' | 'POINTS'; askReference: boolean; onReader?: boolean }
export interface Reason { id: string; name: string; way: 'IN' | 'OUT' }
export interface Settings { taxIncluded: boolean; maxDiscount: string; returnsByManagers: boolean; weighPrefix: string | null; receiptNote: string | null; giftItemId: string | null; giftMonths: number | null; pointsPer: string | null; pointValue: string | null; tips: boolean; pointMonths: number | null; menu: 'OFF' | 'READ' | 'ORDER' }
export interface Coupon { id: string; code: string; name: string; percent: string; startsOn: string | null; endsOn: string | null; minimum: string | null }
export interface Start {
  company: { id: string; name: string; currency: string; decimals: number; details: string | null }
  settings: Settings; roundTo: string | null; stock: boolean; booksReady: boolean
  tills: Till[]; cashiers: Cashier[]; methods: Method[]; reasons: Reason[]; favourites: { itemId: string; name: string }[]; coupons: Coupon[]; tables: boolean; collects: boolean
}
export interface Unit { id: string; symbol: string; decimals: number; quantity: string; price: string | null }
export interface Item {
  id: string; name: string; code: string | null; variantOf: string | null; variant: string | null; hasVariants: boolean; category: string | null
  units: Unit[]; prices: { from: string; price: string; list: boolean }[]; barcodes: { code: string; unitId: string }[]
  taxGroupId: string | null; taxPercent: string | null; counted: boolean; tracking: 'BATCH' | 'SERIAL' | null
}
export interface Customer { id: string; name: string; phone: string | null; email: string | null; limit: string | null; owed: string; credit: string; blocked: boolean; points: number; level: string | null }

/** @property own the cashier typed this price; @property list what it usually costs, or null when nobody set a price */
export interface Line {
  id: string; itemId: string; name: string; unitId: string; symbol: string; decimals: number; quantity: string; price: string; list: string | null; own: boolean; discount: string | null
  taxGroupId: string | null; taxPercent: string | null; note: string | null; returnsLine: string | null; most: string | null; damaged: boolean
  crossStore?: boolean
  /** The code of a gift card that is sold. */
  card?: string | null
  /** What was agreed when the goods were put aside, as `terms` gives it. */
  agreed?: string
  /** At a table: what the kitchen knows, and the line of the table this one was split from. */
  /** Batch or serial numbers, and for a return the ones that were sold. */
  lots?: string[]; soldLots?: string[]
  sent?: string; course?: number | null; guest?: number | null; tableLine?: string
}
export interface Bill { key: string; lines: Line[]; customer: Customer | null; note: string; included: boolean; approvalId: string | null; assortmentId?: string | null; coupon?: Coupon | null; heldAt?: string; name?: string; order?: TableOrder; layaway?: { id: string; number: string; paid: string } }
/** @property part some of the order, to be paid apart. The rest stays at the table */
export interface TableOrder { id: string; version: number; name: string; guests: number; part?: boolean }
/** What the card reader of the till did. */
export interface CardPayment { id: string; methodId: string; state: 'WAITING' | 'PAID' | 'FAILED' | 'CANCELLED'; amount: string; reference: string | null; problem: string | null }
/** @property onCard the payment on the card reader, when it was taken there */
export interface Payment { methodId: string; name: string; kind: Method['kind']; amount: string; received: string | null; reference: string | null; onCard?: string }

/** What was printed. Kept on this device for a while, so it can be printed again. */
export interface Receipt {
  id: string | null; number: string; soldAt: string; cashier: string; customer: string | null; email: string | null; included: boolean
  lines: { description: string; quantity: string; symbol: string; price: string; discount: string | null; amount: string; note: string | null }[]
  tax: string; rounding: string; total: string; tip?: string | null; payments: { name: string; amount: string; received: string | null; reference: string | null }[]
}
export interface SavedReceipt {
  id: string; number: string; soldAt: string; contactId: string | null; contact: string | null; email: string | null; taxIncluded: boolean; total: string
  sourceTill: string; sourceBranch: string | null; crossStore: boolean
  lines: { id: string; itemId: string; unitId: string | null; description: string; quantity: string; left: string; price: string; discount: string | null; taxGroupId: string | null; taxPercent: string | null; amount: string; lots: string[] }[]
}
export interface ShiftSums {
  receipts: number; returns: number; deposits: string; total: string; tax: string; opening: string; in: string; out: string; cash: string
  methods: { methodId: string; name: string; kind: Method['kind']; amount: string }[]; sellers: { name: string; receipts: number; total: string }[]
}
/** Something that happened here and that the server has to hear of. */
export interface Waiting { at?: number; path: '/api/pos/sales' | '/api/pos/cash'; title: string; body: Record<string, unknown>; problem: string | null; crossStore?: boolean; rejectedStatus?: number }

/** Goods that are kept for a customer. */
export interface Layaway {
  id: string; number: string; state: 'OPEN' | 'COLLECTED' | 'CANCELLED'; contactId: string; contact: string; phone: string | null; date: string; keepUntil: string; late: boolean; total: string; paid: string; note: string | null
  lines: { itemId: string; unitId: string; description: string; quantity: string; price: string; listPrice: string | null; discount: string | null; note: string | null }[]
  deposits: { at: string; method: string; amount: string }[]; missing: string[]
}
