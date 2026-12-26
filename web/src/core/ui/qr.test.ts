import { expect, test } from 'vitest'
import { correction, qr, qrPath } from './qr'

test('the correction bytes are those of the worked example in the standard', () => {
  // "01234567" in version 1-M, from annex I of ISO/IEC 18004.
  expect(correction([0x10, 0x20, 0x0c, 0x56, 0x61, 0x80, 0xec, 0x11, 0xec, 0x11, 0xec, 0x11, 0xec, 0x11, 0xec, 0x11], 10)).toEqual([0xa5, 0x24, 0xd4, 0xc1, 0xed, 0x36, 0xc7, 0x87, 0x2c, 0x55])
})

test('a picture grows with its text and says when it cannot', () => {
  expect(qr('A').length).toBe(21)
  expect(qr('https://desk.example.com/asset/find/AST-2026-00001').length).toBe(33)
  expect(qr('x'.repeat(213)).length).toBe(57)
  expect(() => qr('x'.repeat(214))).toThrow('too long')
})

/** Reads the picture back the way a camera does, without repairing anything. */
function read(cells: boolean[][]): string {
  const size = cells.length
  const bit = (r: number, c: number) => (cells[r]![c] ? 1 : 0)
  let format = 0
  for (const [r, c] of [[0, 8], [1, 8], [2, 8], [3, 8], [4, 8], [5, 8], [7, 8], [8, 8], [8, 7], [8, 5], [8, 4], [8, 3], [8, 2], [8, 1], [8, 0]].reverse()) format = (format << 1) | bit(r!, c!)
  const mask = ((format ^ 0x5412) >> 10) & 7
  expect((format ^ 0x5412) >> 13, 'error correction M').toBe(0)
  const flip = [(r: number, c: number) => (r + c) % 2, (r: number) => r % 2, (_: number, c: number) => c % 3, (r: number, c: number) => (r + c) % 3, (r: number, c: number) => ((r >> 1) + Math.floor(c / 3)) % 2, (r: number, c: number) => ((r * c) % 2) + ((r * c) % 3), (r: number, c: number) => (((r * c) % 2) + ((r * c) % 3)) % 2, (r: number, c: number) => (((r + c) % 2) + ((r * c) % 3)) % 2][mask]!
  // Good for versions 2 to 4, which have one small square and one or two blocks.
  const at = size - 7
  const taken = (r: number, c: number) => (r < 9 && c < 9) || (r < 9 && c > size - 9) || (r > size - 9 && c < 9) || r === 6 || c === 6 || (Math.abs(r - at) < 3 && Math.abs(c - at) < 3)
  const bits: number[] = []
  let up = true
  for (let right = size - 1; right > 0; right -= 2, up = !up) {
    if (right === 6) right--
    for (let i = 0; i < size; i++) for (const c of [right, right - 1]) {
      const r = up ? size - 1 - i : i
      if (!taken(r, c)) bits.push(bit(r, c) ^ (flip(r, c) === 0 ? 1 : 0))
    }
  }
  let bytes = Array.from({ length: bits.length >> 3 }, (_, i) => parseInt(bits.slice(i * 8, i * 8 + 8).join(''), 2))
  if (size === 33) bytes = [...bytes.slice(0, 64).filter((_, i) => i % 2 === 0), ...bytes.slice(0, 64).filter((_, i) => i % 2 === 1)]
  const nibbles = bytes.flatMap((b) => [b >> 4, b & 15])
  const length = nibbles[1]! * 16 + nibbles[2]!
  return new TextDecoder().decode(new Uint8Array(Array.from({ length }, (_, i) => nibbles[3 + 2 * i]! * 16 + nibbles[4 + 2 * i]!)))
}

test('what goes in comes out again', () => {
  for (const text of ['http://web.test/a/1', 'https://web.test/asset/find/AST-0001', 'https://desk.example.com/asset/find/AST-2026-00001', 'Größe ✓ 12345']) expect(read(qr(text))).toBe(text)
})

test('the drawing keeps the empty edge a reader needs', () => {
  const { size, path } = qrPath('A')
  expect(size).toBe(29)
  expect(path.startsWith('M4 4h1v1h-1z')).toBe(true)
})
