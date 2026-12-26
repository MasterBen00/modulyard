/** Makes QR pictures by ourselves, so no address ever leaves the app. Follows ISO/IEC 18004: bytes, error correction M, versions 1 to 10. */

/** For each version: error correction bytes in a block, then the number of data bytes in every block. */
const BLOCKS: [number, number[]][] = [
  [10, [16]], [16, [28]], [26, [44]], [18, [32, 32]], [24, [43, 43]], [16, [27, 27, 27, 27]], [18, [31, 31, 31, 31]], [22, [38, 38, 39, 39]], [22, [36, 36, 36, 37, 37]], [26, [43, 43, 43, 43, 44]],
]
/** Where the small squares sit that help a camera with a bent label. */
const ALIGN = [[], [6, 18], [6, 22], [6, 26], [6, 30], [6, 34], [6, 22, 38], [6, 24, 42], [6, 26, 46], [6, 28, 50]]

const EXP: number[] = []
const LOG: number[] = []
for (let i = 0, x = 1; i < 255; i++) {
  EXP[i] = EXP[i + 255] = x
  LOG[x] = i
  x = x & 128 ? (x << 1) ^ 0x11d : x << 1
}
const times = (a: number, b: number) => (a && b ? EXP[LOG[a]! + LOG[b]!]! : 0)

/** The Reed-Solomon bytes that let a reader repair a damaged label. */
export function correction(data: number[], count: number): number[] {
  let generator = [1]
  for (let i = 0; i < count; i++) generator = [...generator, 0].map((g, j) => g ^ times(generator[j - 1] ?? 0, EXP[i]!))
  const rest = [...data, ...Array<number>(count).fill(0)]
  for (let i = 0; i < data.length; i++) {
    const lead = rest[i]!
    generator.forEach((g, j) => (rest[i + j]! ^= times(g, lead)))
  }
  return rest.slice(data.length)
}

function bytesOf(text: string, version: number): number[] {
  const bytes = [...new TextEncoder().encode(text)]
  const room = BLOCKS[version - 1]![1].reduce((a, b) => a + b, 0)
  const bits: number[] = []
  const add = (value: number, length: number) => { for (let i = length - 1; i >= 0; i--) bits.push((value >> i) & 1) }
  add(4, 4)
  add(bytes.length, version < 10 ? 8 : 16)
  bytes.forEach((b) => add(b, 8))
  add(0, Math.min(4, room * 8 - bits.length))
  while (bits.length % 8) bits.push(0)
  const data: number[] = []
  for (let i = 0; i < bits.length; i += 8) data.push(parseInt(bits.slice(i, i + 8).join(''), 2))
  for (let pad = 0xec; data.length < room; pad ^= 0xec ^ 0x11) data.push(pad)
  return data
}

/** The data and correction bytes of all blocks, taken in turns. */
function mixed(text: string, version: number): number[] {
  const [count, sizes] = BLOCKS[version - 1]!
  const data = bytesOf(text, version)
  let at = 0
  const blocks = sizes.map((size) => data.slice(at, (at += size)))
  const extra = blocks.map((b) => correction(b, count))
  const turns = (all: number[][]) => Array.from({ length: Math.max(...all.map((b) => b.length)) }, (_, i) => all.flatMap((b) => (i < b.length ? [b[i]!] : []))).flat()
  return [...turns(blocks), ...turns(extra)]
}

const MASKS: ((r: number, c: number) => boolean)[] = [
  (r, c) => (r + c) % 2 === 0, (r) => r % 2 === 0, (_, c) => c % 3 === 0, (r, c) => (r + c) % 3 === 0, (r, c) => (Math.floor(r / 2) + Math.floor(c / 3)) % 2 === 0,
  (r, c) => ((r * c) % 2) + ((r * c) % 3) === 0, (r, c) => (((r * c) % 2) + ((r * c) % 3)) % 2 === 0, (r, c) => (((r + c) % 2) + ((r * c) % 3)) % 2 === 0,
]
/** Adds check bits to the few bits that describe the picture itself. */
function checked(value: number, length: number, polynomial: number): number {
  const size = polynomial.toString(2).length - 1
  let rest = value << size
  for (let i = length - 1; i >= 0; i--) if ((rest >> (i + size)) & 1) rest ^= polynomial << i
  return (value << size) | rest
}

function draw(version: number, bytes: number[], mask: number): boolean[][] {
  const size = version * 4 + 17
  const cells: (boolean | undefined)[][] = Array.from({ length: size }, () => Array<boolean | undefined>(size).fill(undefined))
  const set = (r: number, c: number, on: boolean) => { if (r >= 0 && c >= 0 && r < size && c < size) cells[r]![c] = on }
  for (const [top, left] of [[0, 0], [0, size - 7], [size - 7, 0]] as const) {
    for (let r = -1; r < 8; r++) for (let c = -1; c < 8; c++) {
      const ring = Math.max(Math.abs(r - 3), Math.abs(c - 3))
      set(top + r, left + c, ring !== 2 && ring < 4)
    }
  }
  const places = ALIGN[version - 1]!
  for (const r of places) for (const c of places) {
    if ((r === 6 && c === 6) || (r === 6 && c === size - 7) || (r === size - 7 && c === 6)) continue
    for (let y = -2; y < 3; y++) for (let x = -2; x < 3; x++) set(r + y, c + x, Math.max(Math.abs(y), Math.abs(x)) !== 1)
  }
  for (let i = 8; i < size - 8; i++) {
    set(6, i, i % 2 === 0)
    set(i, 6, i % 2 === 0)
  }
  // 0 is the code for error correction M.
  const format = checked(mask, 5, 0x537) ^ 0x5412
  for (let i = 0; i < 15; i++) {
    const on = ((format >> i) & 1) === 1
    set(i < 6 ? i : i < 8 ? i + 1 : size - 15 + i, 8, on)
    set(8, i < 8 ? size - 1 - i : i === 8 ? 7 : 14 - i, on)
  }
  set(size - 8, 8, true)
  if (version > 6) {
    const about = checked(version, 6, 0x1f25)
    for (let i = 0; i < 18; i++) {
      const on = ((about >> i) & 1) === 1
      set(Math.floor(i / 3), size - 11 + (i % 3), on)
      set(size - 11 + (i % 3), Math.floor(i / 3), on)
    }
  }
  let bit = 0
  let up = true
  for (let right = size - 1; right > 0; right -= 2, up = !up) {
    if (right === 6) right--
    for (let i = 0; i < size; i++) {
      const r = up ? size - 1 - i : i
      for (const c of [right, right - 1]) {
        if (cells[r]![c] !== undefined) continue
        const on = (((bytes[bit >> 3] ?? 0) >> (7 - (bit & 7))) & 1) === 1
        cells[r]![c] = on !== MASKS[mask]!(r, c)
        bit++
      }
    }
  }
  return cells as boolean[][]
}

/** How hard a pattern is for a camera; lower is better. */
function trouble(cells: boolean[][]): number {
  const size = cells.length
  let sum = 0
  const lines = [...cells, ...cells.map((_, c) => cells.map((row) => row[c]!))]
  for (const line of lines) {
    const text = line.map((on) => (on ? '1' : '0')).join('')
    for (const run of text.match(/0{5,}|1{5,}/g) ?? []) sum += run.length - 2
    for (let i = 0; i + 11 <= size; i++) if (['10111010000', '00001011101'].includes(text.slice(i, i + 11))) sum += 40
  }
  for (let r = 1; r < size; r++) for (let c = 1; c < size; c++) if (cells[r]![c] === cells[r - 1]![c] && cells[r]![c] === cells[r]![c - 1] && cells[r]![c] === cells[r - 1]![c - 1]) sum += 3
  const dark = cells.flat().filter(Boolean).length / (size * size)
  return sum + Math.floor(Math.abs(dark * 100 - 50) / 5) * 10
}

/** Rows of cells, true for black. */
export function qr(text: string): boolean[][] {
  const length = new TextEncoder().encode(text).length
  const version = BLOCKS.findIndex(([, sizes], i) => length + (i < 9 ? 2 : 3) <= sizes.reduce((a, b) => a + b, 0)) + 1
  if (!version) throw new Error('This text is too long for a QR picture.')
  const bytes = mixed(text, version)
  return MASKS.map((_, mask) => draw(version, bytes, mask)).reduce((best, next) => (trouble(next) < trouble(best) ? next : best))
}

/** The same as one path for an SVG whose view is `size` wide, with the empty edge a reader needs. */
export function qrPath(text: string): { size: number; path: string } {
  const cells = qr(text)
  return { size: cells.length + 8, path: cells.flatMap((row, r) => row.flatMap((on, c) => (on ? [`M${c + 4} ${r + 4}h1v1h-1z`] : []))).join('') }
}
