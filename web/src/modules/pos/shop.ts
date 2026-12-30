import type { Item, Start } from './types'

/** The settings as they are at one till. */
export function atShop(start: Start, tillId: string | undefined): Start {
  const shop = start.tills.find((t) => t.id === tillId)?.shop
  if (!shop) return start
  return {
    ...start,
    settings: { ...start.settings, maxDiscount: shop.maxDiscount ?? start.settings.maxDiscount, returnsByManagers: shop.returnsByManagers ?? start.settings.returnsByManagers, receiptNote: shop.receiptNote ?? start.settings.receiptNote },
    favourites: shop.buttons.length ? shop.buttons : start.favourites,
    methods: shop.methods.length ? start.methods.filter((m) => shop.methods.includes(m.id)) : start.methods,
  }
}

/** The items as they are on a day. A till without a connection changes to the next prices by itself. */
export function itemsOn(kept: { items: Item[]; later?: { from: string; items: Item[] } | null } | null, day: string): Item[] {
  if (!kept) return []
  return kept.later && day >= kept.later.from ? kept.later.items : kept.items
}
