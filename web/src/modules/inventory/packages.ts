export interface Content { itemId: string; item: string; quantity: string; unit: string }
export interface Pack { id: string; number: string; kind: string; state: string; insideId: string | null; weight: string | null; volume: string | null; size: string | null; contents: Content[] }
export interface Packed { from: string; to: string | null; contact: string; number: string; order: string | null; reference: string | null; packages: Pack[]; left: Content[] }

const kinds: Record<string, string> = { BOX: 'Box', BAG: 'Bag', CRATE: 'Crate', ROLL: 'Roll', PALLET: 'Pallet', CONTAINER: 'Container', OTHER: 'Package' }

/** Each package right under the one it stands in. */
export function tree(packages: Pack[]) {
  const rows: { pack: Pack; kind: string; level: number }[] = []
  const add = (inside: string | null, level: number) => {
    for (const pack of packages) if (pack.insideId === inside) {
      rows.push({ pack, kind: kinds[pack.kind] ?? 'Package', level })
      add(pack.id, level + 1)
    }
  }
  add(null, 0)
  return rows
}
